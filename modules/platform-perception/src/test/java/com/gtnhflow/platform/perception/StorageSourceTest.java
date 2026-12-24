package com.gtnhflow.platform.perception;

import static com.gtnhflow.platform.perception.PerceptionTestHarness.OVERWORLD;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ConservativeStockSummary;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.platform.perception.PhysicalBlockInfo.ContainerCategory;

final class StorageSourceTest {

    private static final BlockPos3 A = new BlockPos3(4, 64, 3);
    private static final BlockPos3 B = new BlockPos3(7, 64, 3);
    private static final ItemKey ITEM = new ItemKey("test:stored", 7);
    private static final FluidKey WATER = new FluidKey("water");
    private static final Set<AccessCapability> TRANSFER =
        EnumSet.of(AccessCapability.VIEW, AccessCapability.OPEN, AccessCapability.EXTRACT);
    private final PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
    private final PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
    private final WorldPerceptionService service =
        new WorldPerceptionService(PerceptionConfig.defaults(), clock, world, null, null);

    @BeforeEach
    void start() {
        service.onSessionStarted(new SessionId("storage"), OVERWORLD, clock.epochMillis());
        world.adapterAvailability.put("ae2_terminal_inventory", true);
    }

    private void policy(SpatialAccessRule... rules) {
        service.setSpatialAccessPolicy(new SpatialAccessPolicy(Arrays.asList(rules)));
    }

    private TargetRef put(BlockPos3 pos, ContainerCategory category, long token, String network) {
        world.putBlock(OVERWORLD, PhysicalBlockInfo.builder(pos).category(category).instanceToken(token)
            .provenAe2NetworkId(network).build());
        return resolve(pos, null);
    }

    private TargetRef resolve(BlockPos3 pos, String endpoint) {
        return service.resolveTarget(OVERWORLD, pos, endpoint).get();
    }

    private ContainerInventorySnapshot display(TargetRef target, long quantity) {
        return service.ingestVisibleInventory(target, Arrays.asList(
            SlotSnapshot.occupied(0, ITEM, quantity), SlotSnapshot.unknown(1)),
            Collections.singletonList(FluidSlotSnapshot.occupied(0, WATER, quantity, 0))).get();
    }

    @Test
    void personalAccessFollowsThePlayerAndNeverAddsAnotherViewOfOneNetwork() {
        world.playerPos = A;
        world.heldToken = 7;
        TargetRef mobile = service.heldStorageTarget().get();
        policy(SpatialAccessRule.allowBlock("wired", OVERWORLD, A, null, TRANSFER),
            SpatialAccessRule.denyBlock("restricted", OVERWORLD, B, null, EnumSet.of(AccessCapability.EXTRACT)));
        assertFalse(service.evaluateSpatialAccess(mobile, AccessCapability.EXTRACT).allowed());
        assertTrue(service.mayGrantLocalWithdrawal(mobile));
        service.bindWithdrawalAccess(mobile::equals);
        TargetRef wired = put(A, ContainerCategory.AE2_TERMINAL, 11, "grid");
        display(wired, 8);
        display(mobile, 8);
        ConservativeStockSummary stock = service.summarizeConservativeStock(OVERWORLD, TelemetrySource.CLIENT_WORLD, 100);
        assertEquals(8, stock.safeItemCount(ITEM));
        assertEquals(8, stock.safeFluidAmountMb(WATER));
        assertEquals(2, service.windowWithdrawalCandidates(ITEM, 8, 100).size());
        world.playerPos = B;
        assertFalse(service.mayGrantLocalWithdrawal(mobile));
        assertFalse(service.evaluateSpatialAccess(mobile, AccessCapability.EXTRACT).allowed());
        assertEquals(1, service.windowWithdrawalCandidates(ITEM, 8, 100).size());
        world.playerPos = null;
        assertFalse(service.evaluateSpatialAccess(mobile, AccessCapability.VIEW).allowed());
    }

    @Test
    void temporaryTerminalAccessIsInstanceScopedAndCannotGrantWithdrawalOrTrustDisplaySlots() {
        Set<TargetRef> grants = new HashSet<>();
        service.bindStorageViews(grants::contains, (ref, allow) -> {
            if (allow) grants.add(ref);
            else grants.remove(ref);
        }, pos -> grants.stream().anyMatch(ref -> ref.position().equals(pos)));
        TargetRef first = put(A, ContainerCategory.AE2_TERMINAL, 11, "grid");
        TargetRef other = put(B, ContainerCategory.AE2_TERMINAL, 12, "grid");
        assertEquals(first.resourceKey(), other.resourceKey());
        world.adapterAvailability.put("ae2_terminal_inventory", false);
        assertTrue(service.changeStorageView(first, true).contains("不可用"));
        assertTrue(grants.isEmpty());
        world.adapterAvailability.put("ae2_terminal_inventory", true);
        assertTrue(service.changeStorageView(first, true).contains("估算"));
        assertTrue(service.maySampleInventory(OVERWORLD, A, null));
        assertFalse(service.maySampleInventory(OVERWORLD, B, null));
        assertFalse(service.ingestVisibleInventory(other, Collections.emptyList(), Collections.emptyList()).isPresent());
        ContainerInventorySnapshot estimate = display(first, 12);
        assertFalse(estimate.slotOrderTrusted());
        assertEquals(TelemetrySource.CLIENT_WORLD, estimate.stamp().telemetrySource());
        assertFalse(service.latestInventory(first, TelemetrySource.CONTAINER_SYNC).isPresent());
        assertTrue(service.windowWithdrawalCandidates(ITEM, 1, 200).isEmpty());
        assertFalse(service.evaluateSpatialAccess(first, AccessCapability.EXTRACT).allowed());
        service.changeStorageView(first, false);
        assertTrue(service.knownInventories(OVERWORLD).isEmpty());
        service.changeStorageView(first, true);
        TargetRef replacement = put(A, ContainerCategory.AE2_TERMINAL, 13, "grid");
        assertNotEquals(first, replacement);
        assertFalse(service.maySampleInventory(OVERWORLD, A, null));
        assertFalse(service.ingestVisibleInventory(first, estimate.itemSlots(), estimate.fluidSlots()).isPresent());
        assertTrue(service.knownInventories(OVERWORLD).isEmpty());
    }

    @Test
    void unknownNetworksAndLocalStockAreAlternativesAndNeverCombinedToMeetARequest() {
        policy(SpatialAccessRule.allowRegion("area", OVERWORLD, A, B, TRANSFER));
        TargetRef local = put(A, ContainerCategory.LOCAL_CHEST, 11, null);
        TargetRef terminal = put(B, ContainerCategory.AE2_TERMINAL, 12, null);
        display(local, 4);
        ContainerInventorySnapshot estimate = display(terminal, 9);
        ConservativeStockSummary stock = service.summarizeConservativeStock(OVERWORLD, TelemetrySource.CLIENT_WORLD, 100);
        assertEquals(9, stock.safeItemCount(ITEM));
        assertEquals(9, stock.safeFluidAmountMb(WATER));
        assertTrue(stock.unprovenOverlapItems().contains(ITEM));
        assertTrue(stock.unprovenOverlapFluids().contains(WATER));
        assertTrue(service.windowWithdrawalCandidates(ITEM, 10, 100).isEmpty());
        assertEquals(2, service.windowWithdrawalCandidates(ITEM, 4, 100).size());
        List<StorageWithdrawalRequest> candidates = service.windowWithdrawalCandidates(ITEM, 5, 100);
        assertEquals(1, candidates.size());
        StorageWithdrawalRequest request = candidates.get(0);
        assertEquals(terminal, request.targetRef());
        assertEquals(5, request.quantity());
        assertTrue(request.matchesSelection(estimate, clock.monotonicNanos(), 100));
        assertFalse(request.uniqueWholeStackSlot(estimate, clock.monotonicNanos(), 100).isPresent());
        assertThrows(UnsupportedOperationException.class, candidates::clear);
        assertTrue(service.windowWithdrawalCandidates(new ItemKey("test:stored", 7, new NbtDigest("x", "x")),
            1, 100).isEmpty());
        clock.advanceMs(101);
        assertEquals(estimate.stamp(), display(terminal, 9).stamp());
        assertTrue(service.windowWithdrawalCandidates(ITEM, 5, 100).isEmpty());
        assertFalse(request.matchesSelection(display(terminal, 8), clock.monotonicNanos(), 1000));
        service.onSessionInvalidated(service.currentSessionId(), "quit", clock.epochMillis());
        assertTrue(service.windowWithdrawalCandidates(ITEM, 1, 100).isEmpty());
    }

    @Test
    void accessIsCheckedBeforeMergingAliasesAndOnlyFreshExactWholeStacksPassAnOpenWindow() {
        policy(SpatialAccessRule.allowBlock("usable", OVERWORLD, A, null, TRANSFER),
            SpatialAccessRule.allowBlock("limited", OVERWORLD, B, null, EnumSet.of(AccessCapability.VIEW)));
        TargetRef usable = put(A, ContainerCategory.AE2_TERMINAL, 11, "shared");
        TargetRef limited = put(B, ContainerCategory.AE2_TERMINAL, 12, "shared");
        display(usable, 5);
        clock.advanceMs(10);
        display(limited, 5);
        assertEquals(limited, service.knownInventories(OVERWORLD).get(0).targetRef());
        assertEquals(usable, service.windowWithdrawalCandidates(ITEM, 5, 100).get(0).targetRef());
        policy(SpatialAccessRule.allowRegion("only-open", OVERWORLD, A, B,
            EnumSet.of(AccessCapability.VIEW, AccessCapability.OPEN)));
        assertTrue(service.windowWithdrawalCandidates(ITEM, 5, 100).isEmpty());

        policy(SpatialAccessRule.allowBlock("chest", OVERWORLD, A, null, TRANSFER));
        TargetRef chest = put(A, ContainerCategory.NORMAL_CHEST, 16, null);
        service.ingestHoloInventoryCache(OVERWORLD, A,
            Collections.singletonList(SlotSnapshot.occupied(0, ITEM, 6)), Collections.emptyList());
        StorageWithdrawalRequest selection = service.windowWithdrawalCandidates(ITEM, 3, 100).get(0);
        service.ingestAuthoritativeContainerSync(chest, Arrays.asList(
            SlotSnapshot.occupied(17, ITEM, 3), SlotSnapshot.occupied(9, ITEM, 3)), Collections.emptyList());
        assertTrue(service.windowWithdrawalCandidates(ITEM, 3, 100).isEmpty());
        ContainerInventorySnapshot sync = service.ingestAuthoritativeContainerSync(chest, Arrays.asList(
            SlotSnapshot.occupied(17, ITEM, 3), SlotSnapshot.occupied(9, ITEM, 2)), Collections.emptyList()).get();
        assertEquals(17, selection.uniqueWholeStackSlot(sync, clock.monotonicNanos(), 100).getAsInt());
        assertEquals(sync.stamp(), service.windowWithdrawalCandidates(ITEM, 3, 100).get(0).stamp());
        assertTrue(service.windowWithdrawalCandidates(ITEM, 4, 100).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> service.windowWithdrawalCandidates(ITEM, 0, 100));
        assertThrows(IllegalArgumentException.class, () -> service.windowWithdrawalCandidates(ITEM, 1, 0));
    }

    @Test
    void newerLocalChestEstimateSupersedesOldDisplayButNeverAWindowReceipt() {
        policy(SpatialAccessRule.allowBlock("chest", OVERWORLD, A, null, TRANSFER));
        TargetRef chest = put(A, ContainerCategory.LOCAL_CHEST, 11, null);
        ContainerInventorySnapshot first = display(chest, 6);
        clock.advanceMs(20);
        ContainerInventorySnapshot next = service.ingestHoloInventoryCache(OVERWORLD, A,
            Collections.singletonList(SlotSnapshot.occupied(0, ITEM, 4)), Collections.emptyList()).get();
        clock.advanceMs(20);
        assertEquals(first, display(chest, 6));
        assertEquals(next, service.latestInventory(chest, TelemetrySource.HOLO_CACHE).get());
        assertTrue(service.windowWithdrawalCandidates(ITEM, 5, 200).isEmpty());
        assertEquals(first, service.latestInventory(chest, TelemetrySource.CLIENT_WORLD).get());
        ContainerInventorySnapshot sync = service.ingestAuthoritativeContainerSync(chest,
            Collections.singletonList(SlotSnapshot.empty(0)), Collections.emptyList()).get();
        clock.advanceMs(20);
        display(chest, 8);
        assertEquals(sync, service.knownInventories(OVERWORLD).get(0));
        assertTrue(service.windowWithdrawalCandidates(ITEM, 1, 200).isEmpty());
    }

    @Test
    void independentAttachmentsKeepTheirCountsAndPermissionsWithoutSplittingTheHostLock() {
        String left = "gt_cover_side_4";
        String right = "gt_cover_side_5";
        Map<String, Long> endpoints = new LinkedHashMap<>();
        endpoints.put(left, 20L);
        endpoints.put(right, 21L);
        PhysicalBlockInfo.Builder tile = PhysicalBlockInfo.builder(A).instanceToken(3)
            .category(ContainerCategory.DIRECT_STORAGE).independentStorageEndpoints(endpoints);
        world.putBlock(OVERWORLD, tile.build());
        TargetRef host = resolve(A, null);
        TargetRef l = resolve(A, left);
        TargetRef r = resolve(A, right);
        assertEquals(host.resourceKey(), l.resourceKey());
        assertEquals(l.resourceKey(), r.resourceKey());
        policy(SpatialAccessRule.allowBlock("left", OVERWORLD, A, left, TRANSFER));
        assertFalse(service.maySampleInventory(OVERWORLD, A, null));
        assertTrue(service.maySampleInventory(OVERWORLD, A, left));
        assertFalse(service.maySampleInventory(OVERWORLD, A, right));
        display(l, 3);
        policy(SpatialAccessRule.allowBlock("all", OVERWORLD, A, null, TRANSFER));
        display(r, 6);
        display(host, 2);
        assertEquals(3, service.knownInventories(OVERWORLD).size());
        ConservativeStockSummary stock = service.summarizeConservativeStock(OVERWORLD, TelemetrySource.CLIENT_WORLD, 200);
        assertEquals(11, stock.safeItemCount(ITEM));
        assertEquals(Collections.singleton(host.resourceKey()), stock.countedResources());
        assertEquals(r, service.windowWithdrawalCandidates(ITEM, 6, 200).get(0).targetRef());
        assertTrue(service.windowWithdrawalCandidates(ITEM, 7, 200).isEmpty());
        policy(SpatialAccessRule.allowBlock("all", OVERWORLD, A, null, TRANSFER),
            SpatialAccessRule.denyBlock("protected", OVERWORLD, A, right, EnumSet.of(AccessCapability.VIEW)));
        assertEquals(5, service.summarizeConservativeStock(OVERWORLD, TelemetrySource.CLIENT_WORLD, 200).safeItemCount(ITEM));
        assertTrue(service.windowWithdrawalCandidates(ITEM, 6, 200).isEmpty());
        endpoints.remove(right);
        assertEquals(2, service.knownInventories(OVERWORLD).size());
        world.putBlock(OVERWORLD, tile.build());
        assertTrue(service.knownInventories(OVERWORLD).isEmpty());
        assertNotEquals(l, resolve(A, left));
    }
}
