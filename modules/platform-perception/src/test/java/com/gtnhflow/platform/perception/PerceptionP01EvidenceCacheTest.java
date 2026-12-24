package com.gtnhflow.platform.perception;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ConservativeStockSummary;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;

/**
 * P01 acceptance tests: tiered evidence isolation, HoloInventory display-order untrusted slot
 * enforcement, FindIt hint boundary, freshnessMs without capture-time refresh, invalidation on
 * replacement/unload/session change, and shared-inventory deduplication without blind summation
 * (docs/ACCEPTANCE.md P01, specs/platform-perception.md §1 & §3.1).
 */
final class PerceptionP01EvidenceCacheTest {

    @Test
    void holoDisplayCacheNeverMasqueradesAsTrustedContainerSyncAndAuthoritativeSyncWins() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        PerceptionTestHarness.RecordingDiagnosticsSink diag = new PerceptionTestHarness.RecordingDiagnosticsSink();
        WorldPerceptionService perception = new WorldPerceptionService(
            PerceptionConfig.defaults(),
            clock,
            world,
            null,
            diag);

        SessionId session = new SessionId("sess-p01-1");
        perception.onSessionStarted(session, PerceptionTestHarness.OVERWORLD, clock.epochMillis());
        PerceptionTestHarness.allowView(perception);

        BlockPos3 chestPos = new BlockPos3(4, 64, 4);
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(chestPos)
                .blockRegistryName("minecraft:chest")
                .tileTypeId("Chest")
                .instanceToken(101L)
                .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());

        TargetRef chestRef = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, chestPos, null)
            .orElseThrow(AssertionError::new);
        ItemKey ironIngot = new ItemKey("minecraft:iron_ingot", 0);

        // 1. FindIt hint only records candidate coordinates; MUST NOT produce inventory snapshots.
        perception.ingestFindItHints(
            PerceptionTestHarness.OVERWORLD,
            ironIngot,
            Collections.singletonList(chestPos));
        Assertions.assertEquals(1, perception.findItHintsFor(PerceptionTestHarness.OVERWORLD, ironIngot).size());
        Assertions.assertFalse(
            perception.latestInventory(chestRef, TelemetrySource.HOLO_CACHE).isPresent(),
            "FINDIT_HINT must never masquerade as HOLO_CACHE or inventory proof");
        Assertions.assertFalse(
            perception.latestInventory(chestRef, TelemetrySource.CONTAINER_SYNC).isPresent(),
            "FINDIT_HINT must never satisfy CONTAINER_SYNC");

        // 2. HoloInventory merged display shows 8 iron at display index 0 -> slotOrderTrusted MUST be false!
        clock.advanceMs(100L);
        long holoCaptureNanos = clock.monotonicNanos();
        perception.ingestHoloInventoryCache(
            PerceptionTestHarness.OVERWORLD,
            chestPos,
            Collections.singletonList(SlotSnapshot.occupied(0, ironIngot, 8L)),
            Collections.<FluidSlotSnapshot>emptyList());

        Optional<ContainerInventorySnapshot> holoSnap =
            perception.latestInventory(chestRef, TelemetrySource.HOLO_CACHE);
        Assertions.assertTrue(holoSnap.isPresent());
        Assertions.assertEquals(TelemetrySource.HOLO_CACHE, holoSnap.get().stamp().telemetrySource());
        Assertions.assertFalse(
            holoSnap.get().slotOrderTrusted(),
            "HoloInventory display cache MUST NEVER claim trusted slot order for clicking");

        // Requiring CONTAINER_SYNC MUST reject HOLO_CACHE so display index 0 is never clicked!
        Assertions.assertFalse(
            perception.latestInventory(chestRef, TelemetrySource.CONTAINER_SYNC).isPresent(),
            "HOLO_CACHE must never satisfy minimumTrustSource=CONTAINER_SYNC");

        // 3. Open-window CONTAINER_SYNC reveals true physical slots (slot 5 = 3, slot 12 = 5).
        clock.advanceMs(250L);
        perception.ingestAuthoritativeContainerSync(
            chestRef,
            Arrays.asList(
                SlotSnapshot.occupied(5, ironIngot, 3L),
                SlotSnapshot.occupied(12, ironIngot, 5L)),
            Collections.<FluidSlotSnapshot>emptyList());

        ContainerInventorySnapshot syncSnap = perception.latestInventory(chestRef, TelemetrySource.CONTAINER_SYNC)
            .orElseThrow(AssertionError::new);
        Assertions.assertTrue(syncSnap.slotOrderTrusted());
        Assertions.assertEquals(TelemetrySource.CONTAINER_SYNC, syncSnap.stamp().telemetrySource());
        Assertions.assertEquals(2, syncSnap.itemSlots().size());
        Assertions.assertEquals(5, syncSnap.itemSlots().get(0).slotIndex());
        Assertions.assertEquals(12, syncSnap.itemSlots().get(1).slotIndex());

        // Even if a stale/subsequent HoloInventory refresh arrives later, authoritative CONTAINER_SYNC is not displaced!
        clock.advanceMs(100L);
        perception.ingestHoloInventoryCache(
            PerceptionTestHarness.OVERWORLD,
            chestPos,
            Collections.singletonList(SlotSnapshot.occupied(0, ironIngot, 8L)),
            Collections.<FluidSlotSnapshot>emptyList());
        ContainerInventorySnapshot stillSync = perception.latestInventory(chestRef, TelemetrySource.HOLO_CACHE)
            .orElseThrow(AssertionError::new);
        Assertions.assertEquals(TelemetrySource.CONTAINER_SYNC, stillSync.stamp().telemetrySource());
        Assertions.assertTrue(stillSync.slotOrderTrusted());
        Assertions.assertTrue(stillSync.stamp().capturedAtMonotonicNanos() > holoCaptureNanos);
    }

    @Test
    void cacheReadDoesNotRefreshCaptureTimeAndExpiresOrInvalidatesOnReplaceUnloadAndSessionChange() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        WorldPerceptionService perception = new WorldPerceptionService(
            PerceptionConfig.defaults(),
            clock,
            world,
            null,
            null);

        SessionId session1 = new SessionId("sess-p01-fresh-1");
        perception.onSessionStarted(session1, PerceptionTestHarness.OVERWORLD, clock.epochMillis());
        PerceptionTestHarness.allowView(perception);

        BlockPos3 pos = new BlockPos3(6, 64, 6);
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(pos)
                .blockRegistryName("minecraft:chest")
                .tileTypeId("Chest")
                .instanceToken(200L)
                .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());

        TargetRef refV1 = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, pos, null)
            .orElseThrow(AssertionError::new);
        ItemKey copper = new ItemKey("gregtech:gt.metaitem.01", 11035);

        long capturedNanos = clock.monotonicNanos();
        perception.ingestHoloInventoryCache(
            PerceptionTestHarness.OVERWORLD,
            pos,
            Collections.singletonList(SlotSnapshot.occupied(0, copper, 16L)),
            Collections.<FluidSlotSnapshot>emptyList());

        // Advance time and read cache repeatedly: capturedAtMonotonicNanos MUST NOT change!
        clock.advanceMs(600L);
        ContainerInventorySnapshot read1 = perception.latestInventory(refV1, TelemetrySource.HOLO_CACHE)
            .orElseThrow(AssertionError::new);
        Assertions.assertEquals(capturedNanos, read1.stamp().capturedAtMonotonicNanos());
        Assertions.assertEquals(600L, read1.stamp().freshnessMs(clock.monotonicNanos()));

        clock.advanceMs(2_000L);
        ContainerInventorySnapshot read2 = perception.latestInventory(refV1, TelemetrySource.HOLO_CACHE)
            .orElseThrow(AssertionError::new);
        Assertions.assertEquals(capturedNanos, read2.stamp().capturedAtMonotonicNanos());
        Assertions.assertEquals(2_600L, read2.stamp().freshnessMs(clock.monotonicNanos()));

        // Freshness budget 1000ms excludes expired 2600ms cache from stock summary!
        ConservativeStockSummary expiredSummary = perception.summarizeConservativeStock(
            PerceptionTestHarness.OVERWORLD,
            TelemetrySource.HOLO_CACHE,
            1_000L);
        Assertions.assertEquals(0L, expiredSummary.safeItemCount(copper));

        // Block/TileEntity replacement bumps instanceVersion and immediately invalidates old cache!
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(pos)
                .blockRegistryName("minecraft:chest")
                .tileTypeId("Chest")
                .instanceToken(201L)
                .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());
        TargetRef refV2 = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, pos, null)
            .orElseThrow(AssertionError::new);
        Assertions.assertTrue(refV2.instanceVersion() > refV1.instanceVersion());
        Assertions.assertFalse(perception.latestInventory(refV1, TelemetrySource.HOLO_CACHE).isPresent());
        Assertions.assertFalse(perception.latestInventory(refV2, TelemetrySource.HOLO_CACHE).isPresent());

        // Re-ingest for v2, then unload chunk -> immediately invalidated.
        perception.ingestHoloInventoryCache(
            PerceptionTestHarness.OVERWORLD,
            pos,
            Collections.singletonList(SlotSnapshot.occupied(0, copper, 16L)),
            Collections.<FluidSlotSnapshot>emptyList());
        Assertions.assertTrue(perception.latestInventory(refV2, TelemetrySource.HOLO_CACHE).isPresent());

        world.unloadChunk(PerceptionTestHarness.OVERWORLD, pos.x() >> 4, pos.z() >> 4);
        perception.notifyChunkUnloaded(PerceptionTestHarness.OVERWORLD, pos.x() >> 4, pos.z() >> 4);
        Assertions.assertFalse(perception.latestInventory(refV2, TelemetrySource.HOLO_CACHE).isPresent());

        // Session change wipes all cached evidence immediately.
        world.loadChunk(PerceptionTestHarness.OVERWORLD, pos.x() >> 4, pos.z() >> 4);
        TargetRef refV2Reloaded = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, pos, null)
            .orElseThrow(AssertionError::new);
        perception.ingestHoloInventoryCache(
            PerceptionTestHarness.OVERWORLD,
            pos,
            Collections.singletonList(SlotSnapshot.occupied(0, copper, 16L)),
            Collections.<FluidSlotSnapshot>emptyList());
        Assertions.assertEquals(1, perception.knownInventories(PerceptionTestHarness.OVERWORLD).size());

        perception.onSessionInvalidated(session1, "WORLD_SWITCH", clock.epochMillis());
        perception.onSessionStarted(new SessionId("sess-p01-fresh-2"), PerceptionTestHarness.OVERWORLD, clock.epochMillis());
        PerceptionTestHarness.allowView(perception);
        Assertions.assertTrue(perception.knownInventories(PerceptionTestHarness.OVERWORLD).isEmpty());
        Assertions.assertFalse(perception.latestInventory(refV2Reloaded, TelemetrySource.HOLO_CACHE).isPresent());
    }

    @Test
    void sharedStockAcrossGtChestAndAe2TerminalCountsOnceAndNeverBlindlyAddsUnprovenSources() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        WorldPerceptionService perception = new WorldPerceptionService(
            PerceptionConfig.defaults(),
            clock,
            world,
            null,
            null);

        SessionId session = new SessionId("sess-p01-shared");
        perception.onSessionStarted(session, PerceptionTestHarness.OVERWORLD, clock.epochMillis());
        PerceptionTestHarness.allowView(perception);

        BlockPos3 gtChestPos = new BlockPos3(2, 64, 2);
        BlockPos3 ae2Term1Pos = new BlockPos3(5, 64, 2);
        BlockPos3 ae2Term2Pos = new BlockPos3(8, 64, 2);

        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(gtChestPos)
                .blockRegistryName("gregtech:gt.blockmachines")
                .tileTypeId("BaseMetaTileEntity")
                .instanceToken(301L)
                .category(PhysicalBlockInfo.ContainerCategory.DIRECT_STORAGE)
                .adjacentSharedNetworkBus(true)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(ae2Term1Pos)
                .blockRegistryName("appliedenergistics2:tile.BlockCableBus")
                .tileTypeId("TileCableBus")
                .instanceToken(302L)
                .category(PhysicalBlockInfo.ContainerCategory.AE2_TERMINAL)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(ae2Term2Pos)
                .blockRegistryName("appliedenergistics2:tile.BlockCableBus")
                .tileTypeId("TileCableBus")
                .instanceToken(303L)
                .category(PhysicalBlockInfo.ContainerCategory.AE2_TERMINAL)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());

        ItemKey steelIngot = new ItemKey("gregtech:gt.metaitem.01", 11305);
        ItemKey redstone = new ItemKey("minecraft:redstone", 0);

        // Same 8 steel ingots visible in GT chest AND in two unknown-network AE2 terminals (+ 12 redstone only in AE2).
        perception.ingestClientWorldInventory(
            PerceptionTestHarness.OVERWORLD,
            gtChestPos,
            null,
            Collections.singletonList(SlotSnapshot.occupied(0, steelIngot, 8L)),
            Collections.<FluidSlotSnapshot>emptyList());
        perception.ingestHoloInventoryCache(
            PerceptionTestHarness.OVERWORLD,
            ae2Term1Pos,
            Arrays.asList(
                SlotSnapshot.occupied(0, steelIngot, 8L),
                SlotSnapshot.occupied(1, redstone, 12L)),
            Collections.<FluidSlotSnapshot>emptyList());
        perception.ingestHoloInventoryCache(
            PerceptionTestHarness.OVERWORLD,
            ae2Term2Pos,
            Collections.singletonList(SlotSnapshot.occupied(0, steelIngot, 8L)),
            Collections.<FluidSlotSnapshot>emptyList());

        // Unknown networks remain separate candidates. No evidence proves these terminals are identical.
        List<ContainerInventorySnapshot> known = perception.knownInventories(PerceptionTestHarness.OVERWORLD);
        Assertions.assertEquals(3, known.size(), "GT chest and two unproven AE2 endpoints");

        // Conservative summary counts the shared 8 steel ingots ONCE (8, NOT 16 or 24!) and flags overlap.
        ConservativeStockSummary summary = perception.summarizeConservativeStock(
            PerceptionTestHarness.OVERWORLD,
            TelemetrySource.HOLO_CACHE,
            5_000L);
        Assertions.assertEquals(8L, summary.safeItemCount(steelIngot), "Shared stock must count as 8, never 16");
        Assertions.assertTrue(
            summary.unprovenOverlapItems().contains(steelIngot),
            "Overlapping item across GT chest and AE2 terminal must be marked unproven-independent");
        Assertions.assertEquals(12L, summary.safeItemCount(redstone));
    }

    @Test
    void provenIndependentChestsSumCleanlyWhileDoubleChestHalvesCountOnce() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        WorldPerceptionService perception = new WorldPerceptionService(
            PerceptionConfig.defaults(),
            clock,
            world,
            null,
            null);

        perception.onSessionStarted(new SessionId("sess-p01-indep"), PerceptionTestHarness.OVERWORLD, clock.epochMillis());
        PerceptionTestHarness.allowView(perception);

        BlockPos3 halfA = new BlockPos3(0, 64, 0);
        BlockPos3 halfB = new BlockPos3(1, 64, 0);
        BlockPos3 separateChest = new BlockPos3(4, 64, 0);

        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(halfA)
                .blockRegistryName("minecraft:chest")
                .tileTypeId("Chest")
                .instanceToken(401L)
                .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
                .connectedChestPartner(halfB)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(halfB)
                .blockRegistryName("minecraft:chest")
                .tileTypeId("Chest")
                .instanceToken(402L)
                .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
                .connectedChestPartner(halfA)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(separateChest)
                .blockRegistryName("minecraft:chest")
                .tileTypeId("Chest")
                .instanceToken(403L)
                .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());

        ItemKey coal = new ItemKey("minecraft:coal", 0);

        // Both halves of the same double chest report 8 coal -> MUST deduplicate to 8!
        perception.ingestHoloInventoryCache(
            PerceptionTestHarness.OVERWORLD,
            halfA,
            Collections.singletonList(SlotSnapshot.occupied(0, coal, 8L)),
            Collections.<FluidSlotSnapshot>emptyList());
        perception.ingestHoloInventoryCache(
            PerceptionTestHarness.OVERWORLD,
            halfB,
            Collections.singletonList(SlotSnapshot.occupied(0, coal, 8L)),
            Collections.<FluidSlotSnapshot>emptyList());
        // Separate independent chest reports 5 coal -> total 8 + 5 = 13!
        perception.ingestHoloInventoryCache(
            PerceptionTestHarness.OVERWORLD,
            separateChest,
            Collections.singletonList(SlotSnapshot.occupied(0, coal, 5L)),
            Collections.<FluidSlotSnapshot>emptyList());

        Assertions.assertEquals(2, perception.knownInventories(PerceptionTestHarness.OVERWORLD).size());
        ConservativeStockSummary summary = perception.summarizeConservativeStock(
            PerceptionTestHarness.OVERWORLD,
            TelemetrySource.HOLO_CACHE,
            5_000L);
        Assertions.assertEquals(13L, summary.safeItemCount(coal));
        Assertions.assertTrue(summary.unprovenOverlapItems().isEmpty());
    }
}
