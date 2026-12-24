package com.gtnhflow.platform.perception;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.SpatialAccessDecision;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.platform.perception.adapter.Mc1710WorldProbeAccess;

/**
 * P03 acceptance tests + physical double-chest / trapped-chest boundaries, loaded-chunk sparse
 * topology cache, and optional adapter graceful degradation (docs/ACCEPTANCE.md P03,
 * specs/platform-perception.md §3).
 */
final class PerceptionP03SpatialAccessAndTopologyTest {

    @Test
    void spatialAccessEnforcesDefaultDenyDenyWinsOverlapIntersectionAndNoNetworkSpread() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        PerceptionTestHarness.InMemoryConfigService configService = new PerceptionTestHarness.InMemoryConfigService();
        PerceptionTestHarness.RecordingDiagnosticsSink diag = new PerceptionTestHarness.RecordingDiagnosticsSink();

        WorldPerceptionService perception = new WorldPerceptionService(
            PerceptionConfig.defaults(),
            clock,
            world,
            configService,
            diag);

        SessionId session = new SessionId("sess-p03-access");
        perception.onSessionStarted(session, PerceptionTestHarness.OVERWORLD, clock.epochMillis());

        BlockPos3 unauthPos = new BlockPos3(0, 64, 0);
        BlockPos3 readOnlyPos = new BlockPos3(2, 64, 2);
        BlockPos3 overlapPos = new BlockPos3(6, 64, 6);
        BlockPos3 denyOverlapPos = new BlockPos3(8, 64, 8);
        BlockPos3 ae2TermA = new BlockPos3(10, 64, 2);
        BlockPos3 ae2TermB = new BlockPos3(14, 64, 2);

        world.putBlock(PerceptionTestHarness.OVERWORLD, singleChest(unauthPos, 1L));
        world.putBlock(PerceptionTestHarness.OVERWORLD, singleChest(readOnlyPos, 2L));
        world.putBlock(PerceptionTestHarness.OVERWORLD, singleChest(overlapPos, 3L));
        world.putBlock(PerceptionTestHarness.OVERWORLD, singleChest(denyOverlapPos, 4L));
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(ae2TermA)
                .blockRegistryName("appliedenergistics2:tile.BlockCableBus")
                .tileTypeId("TileCableBus")
                .instanceToken(5L)
                .category(PhysicalBlockInfo.ContainerCategory.AE2_TERMINAL)
                .provenAe2NetworkId("me-net-alpha")
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(ae2TermB)
                .blockRegistryName("appliedenergistics2:tile.BlockCableBus")
                .tileTypeId("TileCableBus")
                .instanceToken(6L)
                .category(PhysicalBlockInfo.ContainerCategory.AE2_TERMINAL)
                .provenAe2NetworkId("me-net-alpha")
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());

        TargetRef unauthRef = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, unauthPos, null).orElseThrow(AssertionError::new);
        TargetRef readOnlyRef = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, readOnlyPos, null).orElseThrow(AssertionError::new);
        TargetRef overlapRef = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, overlapPos, null).orElseThrow(AssertionError::new);
        TargetRef denyOverlapRef = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, denyOverlapPos, null).orElseThrow(AssertionError::new);
        TargetRef ae2RefA = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, ae2TermA, null).orElseThrow(AssertionError::new);
        TargetRef ae2RefB = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, ae2TermB, null).orElseThrow(AssertionError::new);

        // Both AE2 terminals share the same proven AE2 network ResourceKey!
        Assertions.assertEquals(ae2RefA.resourceKey(), ae2RefB.resourceKey());

        // Persist policy via ConfigService and reload through SpatialAccessPolicyCodec.
        SpatialAccessPolicy policy = new SpatialAccessPolicy(
            Arrays.asList(
                SpatialAccessRule.allowRegion(
                    "readonly-zone",
                    PerceptionTestHarness.OVERWORLD,
                    new BlockPos3(1, 60, 1),
                    new BlockPos3(7, 70, 7),
                    EnumSet.of(AccessCapability.VIEW)),
                SpatialAccessRule.allowRegion(
                    "broad-work-zone",
                    PerceptionTestHarness.OVERWORLD,
                    new BlockPos3(5, 60, 5),
                    new BlockPos3(9, 70, 9),
                    EnumSet.of(AccessCapability.VIEW, AccessCapability.OPEN, AccessCapability.EXTRACT, AccessCapability.INSERT)),
                SpatialAccessRule.denyBlock(
                    "no-extract-box",
                    PerceptionTestHarness.OVERWORLD,
                    denyOverlapPos,
                    null,
                    EnumSet.of(AccessCapability.EXTRACT)),
                SpatialAccessRule.allowBlock(
                    "single-ae2-terminal-only",
                    PerceptionTestHarness.OVERWORLD,
                    ae2TermA,
                    null,
                    EnumSet.allOf(AccessCapability.class))));

        Map<String, String> encoded = SpatialAccessPolicyCodec.encodeEntries(policy);
        configService.write(
            new ConfigSnapshot(
                1,
                ConfigScope.WORLD_PROFILE,
                PerceptionTestHarness.DEFAULT_WORLD,
                SpatialAccessPolicyCodec.CONFIG_NAMESPACE,
                encoded));
        perception.reloadSpatialPolicyFromConfig(PerceptionTestHarness.DEFAULT_WORLD);

        // 1. Unauthorized zone -> default deny.
        SpatialAccessDecision dUnauth = perception.evaluateSpatialAccess(unauthRef, AccessCapability.VIEW);
        Assertions.assertFalse(dUnauth.allowed());
        Assertions.assertEquals("DEFAULT_DENY", dUnauth.reasonCode());

        // 2. Read-only zone -> VIEW allowed, OPEN/EXTRACT denied.
        Assertions.assertTrue(perception.evaluateSpatialAccess(readOnlyRef, AccessCapability.VIEW).allowed());
        Assertions.assertFalse(perception.evaluateSpatialAccess(readOnlyRef, AccessCapability.OPEN).allowed());
        Assertions.assertFalse(perception.evaluateSpatialAccess(readOnlyRef, AccessCapability.EXTRACT).allowed());

        // 3. Overlapping ALLOW regions (broad + read-only) -> minimal intersection = {VIEW} only!
        Assertions.assertTrue(perception.evaluateSpatialAccess(overlapRef, AccessCapability.VIEW).allowed());
        SpatialAccessDecision overlapExtract = perception.evaluateSpatialAccess(overlapRef, AccessCapability.EXTRACT);
        Assertions.assertFalse(overlapExtract.allowed());
        Assertions.assertEquals("OVERLAP_INTERSECTION_DENIED", overlapExtract.reasonCode());

        // 4. Overlapping ALLOW + explicit DENY -> DENY wins!
        Assertions.assertTrue(perception.evaluateSpatialAccess(denyOverlapRef, AccessCapability.OPEN).allowed());
        SpatialAccessDecision denyExtract = perception.evaluateSpatialAccess(denyOverlapRef, AccessCapability.EXTRACT);
        Assertions.assertFalse(denyExtract.allowed());
        Assertions.assertEquals("EXPLICIT_DENY", denyExtract.reasonCode());
        Assertions.assertEquals("no-extract-box", denyExtract.ruleSource());

        // 5. Authorizing AE2 terminal A MUST NOT spread to terminal B on the same AE2 network!
        Assertions.assertTrue(perception.evaluateSpatialAccess(ae2RefA, AccessCapability.EXTRACT).allowed());
        SpatialAccessDecision termBDecision = perception.evaluateSpatialAccess(ae2RefB, AccessCapability.VIEW);
        Assertions.assertFalse(termBDecision.allowed(), "Authorizing one entry must NOT spread to shared network");
        Assertions.assertEquals("DEFAULT_DENY", termBDecision.reasonCode());

        // 6. Malformed ConfigSnapshot fails closed and logs SPATIAL_POLICY_PARSE_ERROR!
        configService.write(
            new ConfigSnapshot(
                1,
                ConfigScope.WORLD_PROFILE,
                PerceptionTestHarness.DEFAULT_WORLD,
                SpatialAccessPolicyCodec.CONFIG_NAMESPACE,
                Collections.singletonMap("rule.broken", "NOT_A_VALID_RULE")));
        perception.reloadSpatialPolicyFromConfig(PerceptionTestHarness.DEFAULT_WORLD);
        SpatialAccessDecision failClosed = perception.evaluateSpatialAccess(ae2RefA, AccessCapability.VIEW);
        Assertions.assertFalse(failClosed.allowed());
        Assertions.assertEquals("POLICY_PARSE_ERROR", failClosed.reasonCode());
        Assertions.assertTrue(diag.hasReasonCode("SPATIAL_POLICY_PARSE_ERROR"));
    }

    @Test
    void doubleChestMergesSameKindRejectsNormalPlusTrappedAndHalfProtectedDeniesWholeChest() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        WorldPerceptionService perception = new WorldPerceptionService(
            PerceptionConfig.defaults(),
            clock,
            world,
            null,
            null);

        perception.onSessionStarted(new SessionId("sess-p03-chests"), PerceptionTestHarness.OVERWORLD, clock.epochMillis());

        // Connected normal double chest: (1,64,1) + (2,64,1)
        BlockPos3 dcLeft = new BlockPos3(1, 64, 1);
        BlockPos3 dcRight = new BlockPos3(2, 64, 1);
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(dcLeft)
                .blockRegistryName("minecraft:chest")
                .tileTypeId("Chest")
                .instanceToken(10L)
                .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(dcRight)
                .blockRegistryName("minecraft:chest")
                .tileTypeId("Chest")
                .instanceToken(11L)
                .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());

        // Adjacent normal chest (5,64,1) and trapped chest (6,64,1) -> MUST NEVER merge!
        BlockPos3 normalAdj = new BlockPos3(5, 64, 1);
        BlockPos3 trappedAdj = new BlockPos3(6, 64, 1);
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(normalAdj)
                .blockRegistryName("minecraft:chest")
                .tileTypeId("Chest")
                .instanceToken(12L)
                .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
                .connectedChestPartner(trappedAdj) // Even a bogus partner hint MUST be rejected!
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(trappedAdj)
                .blockRegistryName("minecraft:trapped_chest")
                .tileTypeId("Chest")
                .instanceToken(13L)
                .category(PhysicalBlockInfo.ContainerCategory.TRAPPED_CHEST)
                .connectedChestPartner(normalAdj)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());

        ResourceKey keyLeft = perception.canonicalResourceKey(PerceptionTestHarness.OVERWORLD, dcLeft)
            .orElseThrow(AssertionError::new);
        ResourceKey keyRight = perception.canonicalResourceKey(PerceptionTestHarness.OVERWORLD, dcRight)
            .orElseThrow(AssertionError::new);
        Assertions.assertEquals(keyLeft, keyRight, "Both halves of a double chest MUST share one ResourceKey");
        Assertions.assertEquals("container.double_chest", keyLeft.namespace());

        ResourceKey keyNormal = perception.canonicalResourceKey(PerceptionTestHarness.OVERWORLD, normalAdj)
            .orElseThrow(AssertionError::new);
        ResourceKey keyTrapped = perception.canonicalResourceKey(PerceptionTestHarness.OVERWORLD, trappedAdj)
            .orElseThrow(AssertionError::new);
        Assertions.assertNotEquals(
            keyNormal,
            keyTrapped,
            "Adjacent normal chest and trapped chest MUST NEVER merge into a double chest");
        Assertions.assertEquals("container.chest", keyNormal.namespace());
        Assertions.assertEquals("container.trapped_chest", keyTrapped.namespace());

        // Half-protected double chest: left half inside ALLOW zone, right half explicitly DENIED!
        perception.setSpatialAccessPolicy(
            new SpatialAccessPolicy(
                Arrays.asList(
                    SpatialAccessRule.allowRegion(
                        "allow-both",
                        PerceptionTestHarness.OVERWORLD,
                        new BlockPos3(0, 60, 0),
                        new BlockPos3(3, 70, 3),
                        EnumSet.allOf(AccessCapability.class)),
                    SpatialAccessRule.denyBlock(
                        "protect-right-half",
                        PerceptionTestHarness.OVERWORLD,
                        dcRight,
                        null,
                        EnumSet.allOf(AccessCapability.class)))));

        TargetRef leftRef = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, dcLeft, null).orElseThrow(AssertionError::new);
        TargetRef rightRef = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, dcRight, null).orElseThrow(AssertionError::new);

        SpatialAccessDecision fromLeft = perception.evaluateSpatialAccess(leftRef, AccessCapability.EXTRACT);
        SpatialAccessDecision fromRight = perception.evaluateSpatialAccess(rightRef, AccessCapability.EXTRACT);
        Assertions.assertFalse(
            fromLeft.allowed(),
            "Half-protected double chest MUST be rejected even when accessed from the allowed half");
        Assertions.assertTrue(fromLeft.reasonCode().startsWith("DOUBLE_CHEST_HALF_DENIED:"));
        Assertions.assertFalse(fromRight.allowed());
    }

    @Test
    void sparseTopologyMarksUnloadedExplicitlyRespectsSoftBudgetAndAdaptersDegradeGracefully() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        PerceptionTestHarness.RecordingDiagnosticsSink diag = new PerceptionTestHarness.RecordingDiagnosticsSink();

        WorldPerceptionService perception = new WorldPerceptionService(
            PerceptionConfig.defaults(),
            clock,
            world,
            null,
            diag);
        perception.onSessionStarted(new SessionId("sess-p03-topo"), PerceptionTestHarness.OVERWORLD, clock.epochMillis());

        // Chunk (0, 0) is loaded; chunk (1, 0) is unloaded.
        world.unloadChunk(PerceptionTestHarness.OVERWORLD, 1, 0);
        BlockPos3 solidPos = new BlockPos3(15, 64, 5);
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(solidPos)
                .blockRegistryName("minecraft:stone")
                .instanceToken(1L)
                .topologyState(BlockTopologyState.SOLID)
                .build());

        BlockPos3 center = new BlockPos3(15, 64, 5);
        Optional<SparseTopologySnapshot> snapOpt = perception.latestTopology(PerceptionTestHarness.OVERWORLD, center, 2);
        Assertions.assertTrue(snapOpt.isPresent());
        SparseTopologySnapshot snap = snapOpt.get();

        Assertions.assertEquals(BlockTopologyState.SOLID, snap.stateAt(solidPos));
        Assertions.assertEquals(BlockTopologyState.AIR, snap.stateAt(new BlockPos3(14, 64, 5)));
        Assertions.assertEquals(
            BlockTopologyState.UNLOADED,
            snap.stateAt(new BlockPos3(16, 64, 5)),
            "Unloaded chunk cells MUST be explicitly marked UNLOADED, never AIR");
        Assertions.assertEquals(
            0,
            world.unloadedBlockAccessAttempts,
            "SparseTopologyCache must NEVER query or force-load unloaded chunks");
        Assertions.assertFalse(snap.degradedPartial());

        // Cache hit preserves capturedAtMonotonicNanos.
        long originalCapture = snap.stamp().capturedAtMonotonicNanos();
        clock.advanceMs(500L);
        SparseTopologySnapshot cachedSnap = perception.latestTopology(PerceptionTestHarness.OVERWORLD, center, 2)
            .orElseThrow(AssertionError::new);
        Assertions.assertEquals(originalCapture, cachedSnap.stamp().capturedAtMonotonicNanos());
        Assertions.assertEquals(500L, cachedSnap.stamp().freshnessMs(clock.monotonicNanos()));

        // Soft budget degradation: simulate slow monotonic clock advancing 2ms per read against 3ms budget.
        PerceptionTestHarness.MutableClock slowClock = new PerceptionTestHarness.MutableClock();
        slowClock.autoAdvancePerMonotonicReadNanos = 2_000_000L;
        PerceptionConfig tightBudget = PerceptionConfig.builder()
            .topologySoftBudgetNanos(3_000_000L)
            .build();
        WorldPerceptionService budgetPerception = new WorldPerceptionService(tightBudget, slowClock, world, null, diag);
        budgetPerception.onSessionStarted(new SessionId("sess-budget"), PerceptionTestHarness.OVERWORLD, slowClock.epochMillis());
        SparseTopologySnapshot degraded = budgetPerception.latestTopology(PerceptionTestHarness.OVERWORLD, center, 3)
            .orElseThrow(AssertionError::new);
        Assertions.assertTrue(degraded.degradedPartial(), "Exceeding soft budget must degrade cleanly to partial snapshot");
        Assertions.assertTrue(diag.hasReasonCode("TOPOLOGY_SOFT_BUDGET_DEGRADED"));

        // Optional mod adapters instantiate cleanly and report unavailable without crashing when mods are absent.
        Mc1710WorldProbeAccess headlessAdapterAccess = new Mc1710WorldProbeAccess(clock);
        Assertions.assertFalse(headlessAdapterAccess.isAdapterAvailable("waila"));
        Assertions.assertFalse(headlessAdapterAccess.isAdapterAvailable("findit"));
        Assertions.assertFalse(headlessAdapterAccess.isAdapterAvailable("holo_inventory"));
        Assertions.assertFalse(headlessAdapterAccess.isAdapterAvailable("gt5u"));
        Assertions.assertFalse(headlessAdapterAccess.isAdapterAvailable("ae2"));
        Assertions.assertFalse(headlessAdapterAccess.isAdapterAvailable("storage_drawers"));
        Assertions.assertFalse(headlessAdapterAccess.isAdapterAvailable("jabba"));
        Assertions.assertTrue(headlessAdapterAccess.adapterUnavailableReason("waila").isPresent());
    }

    private static PhysicalBlockInfo singleChest(BlockPos3 pos, long token) {
        return PhysicalBlockInfo.builder(pos)
            .blockRegistryName("minecraft:chest")
            .tileTypeId("Chest")
            .instanceToken(token)
            .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
            .topologyState(BlockTopologyState.INTERACTABLE)
            .build();
    }
}
