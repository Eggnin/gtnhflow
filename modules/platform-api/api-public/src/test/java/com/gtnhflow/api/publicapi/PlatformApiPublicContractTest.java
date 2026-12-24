package com.gtnhflow.api.publicapi;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.action.ExecutionMode;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.diagnostics.OpenWindowFieldState;
import com.gtnhflow.api.publicapi.diagnostics.PlayerFieldState;
import com.gtnhflow.api.publicapi.gate.CostComponent;
import com.gtnhflow.api.publicapi.gate.CostVector;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateDecisionStatus;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.gate.GateReason;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.EvidenceState;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.ConservativeStockSummary;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;

final class PlatformApiPublicContractTest {

    private static ContainerInventorySnapshot inventory(
        TargetRef target, TelemetrySource source, long nanos, boolean trusted, SlotSnapshot... slots) {
        SnapshotStamp stamp = new SnapshotStamp(target.sessionId(), target.dimensionId(), source, nanos, 1L, 1L);
        return new ContainerInventorySnapshot(target, stamp, trusted, Arrays.asList(slots), Collections.emptyList());
    }

    @Test
    void withdrawalMatchesOnlyFreshSelectedEvidenceAndCountsWithoutOverflow() {
        DimensionId dim = new DimensionId(0);
        TargetRef target = new TargetRef(new SessionId("s"), dim, new BlockPos3(1, 64, 2), null, 1L,
            new ResourceKey("block", dim, "1,64,2"));
        ItemKey item = new ItemKey("test:item", 1);
        SlotSnapshot first = SlotSnapshot.occupied(9, item, Long.MAX_VALUE - 1L);
        SlotSnapshot other = SlotSnapshot.occupied(2, new ItemKey("test:item", 2), 2L);
        SlotSnapshot second = SlotSnapshot.occupied(3, item, 2L);
        long now = 2_000_000L;
        TelemetrySource display = TelemetrySource.HOLO_CACHE;
        ContainerInventorySnapshot selected = inventory(target, display, now, false, first, other, second);
        StorageWithdrawalRequest request = new StorageWithdrawalRequest(target, selected.stamp(), item, Long.MAX_VALUE);
        Assertions.assertTrue(request.matchesSelection(selected, now + 1_000_000L, 1L));
        Assertions.assertFalse(request.matchesSelection(selected, now + 2_000_000L, 1L));
        Assertions.assertFalse(request.matchesSelection(selected, now - 1L, 1L));
        Assertions.assertFalse(request.matchesSelection(selected, now, 0L));
        Assertions.assertFalse(request.matchesSelection(inventory(target, display, now, false, first, other), now, 1L));
        Assertions.assertFalse(request.matchesSelection(inventory(target, display, now - 1L, false, first, second), now, 1L));
        TargetRef replaced = new TargetRef(target.sessionId(), dim, target.position(), null, 2L, target.resourceKey());
        Assertions.assertFalse(request.matchesSelection(inventory(replaced, display, now, false, first, second), now, 1L));
        ContainerInventorySnapshot hint = inventory(target, TelemetrySource.FINDIT_HINT, now, false, second);
        Assertions.assertFalse(new StorageWithdrawalRequest(target, hint.stamp(), item, 1L).matchesSelection(hint, now, 1L));
    }

    @Test
    void withdrawalRequiresUniqueExactStackInTrustedSubsequentSync() {
        DimensionId dim = new DimensionId(0);
        TargetRef target = new TargetRef(new SessionId("s"), dim, new BlockPos3(1, 64, 2), null, 1L,
            new ResourceKey("block", dim, "1,64,2"));
        ItemKey item = new ItemKey("test:item", 1);
        long now = 2_000_000L;
        ContainerInventorySnapshot display = inventory(
            target, TelemetrySource.HOLO_CACHE, now - 1L, false, SlotSnapshot.occupied(42, item, 8L));
        StorageWithdrawalRequest request = new StorageWithdrawalRequest(target, display.stamp(), item, 3L);
        TelemetrySource sync = TelemetrySource.CONTAINER_SYNC;
        SlotSnapshot exact = SlotSnapshot.occupied(1, item, 3L);
        SlotSnapshot larger = SlotSnapshot.occupied(0, item, 5L);
        ContainerInventorySnapshot valid = inventory(target, sync, now, true, larger, exact);
        Assertions.assertEquals(1, request.uniqueWholeStackSlot(valid, now, 1L).getAsInt());
        Assertions.assertFalse(request.uniqueWholeStackSlot(valid, now + 2_000_000L, 1L).isPresent());
        Assertions.assertFalse(request.uniqueWholeStackSlot(valid, now - 1L, 1L).isPresent());
        Assertions.assertFalse(request.uniqueWholeStackSlot(valid, now, -1L).isPresent());
        TargetRef replaced = new TargetRef(target.sessionId(), dim, target.position(), null, 2L, target.resourceKey());
        for (ContainerInventorySnapshot invalid : Arrays.asList(
            inventory(replaced, sync, now, true, larger, exact),
            inventory(target, TelemetrySource.HOLO_CACHE, now, true, larger, exact),
            inventory(target, sync, now, false, larger, exact),
            inventory(target, sync, now - 2L, true, larger, exact),
            inventory(target, sync, now, true, larger),
            inventory(target, sync, now, true, exact, SlotSnapshot.occupied(0, item, 3L)),
            inventory(target, sync, now, true, exact, SlotSnapshot.unknown(0)),
            inventory(target, sync, now, true, exact, SlotSnapshot.empty(1)),
            inventory(target, sync, now, true, exact, SlotSnapshot.empty(Integer.MAX_VALUE)))) {
            Assertions.assertFalse(request.uniqueWholeStackSlot(invalid, now, 1L).isPresent(), invalid.toString());
        }
    }

    @Test
    void stockSummaryPreservesCountsAndOverlapEvidenceAcrossCacheUpdates() {
        ItemKey item = new ItemKey("test:item", 0);
        Map<ItemKey, Long> counts = new HashMap<>();
        counts.put(item, 12L);
        Set<ItemKey> overlaps = new HashSet<>();
        overlaps.add(item);
        ConservativeStockSummary summary = new ConservativeStockSummary(
            counts, Collections.emptyMap(), overlaps, Collections.emptySet(), Collections.emptySet(), 1);

        counts.clear();
        overlaps.clear();
        Assertions.assertEquals(12L, summary.safeItemCount(item));
        Assertions.assertTrue(summary.unprovenOverlapItems().contains(item));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> summary.safeItemCounts().clear());
        Assertions.assertThrows(UnsupportedOperationException.class, () -> summary.unprovenOverlapItems().clear());
    }

    @Test
    void withdrawalSelectionRequiresPositiveQuantityAndMatchingEvidence() {
        SessionId session = new SessionId("session");
        DimensionId dim = new DimensionId(0);
        TargetRef target = new TargetRef(
            session, dim, new BlockPos3(1, 64, 2), null, 3L, new ResourceKey("block", dim, "1,64,2"));
        SnapshotStamp stamp = new SnapshotStamp(session, dim, TelemetrySource.HOLO_CACHE, 1L, 2L, 4L);
        ItemKey item = new ItemKey("test:item", 2, new NbtDigest("hash", "{tag:1}"));
        StorageWithdrawalRequest request = new StorageWithdrawalRequest(target, stamp, item, Long.MAX_VALUE);
        Assertions.assertEquals(target, request.targetRef());
        Assertions.assertEquals(stamp, request.stamp());
        Assertions.assertEquals(item, request.itemKey());
        Assertions.assertEquals(Long.MAX_VALUE, request.quantity());

        SnapshotStamp previous = new SnapshotStamp(new SessionId("old"), dim, TelemetrySource.HOLO_CACHE, 1L, 2L, 4L);
        SnapshotStamp elsewhere = new SnapshotStamp(session, new DimensionId(1), TelemetrySource.HOLO_CACHE, 1L, 2L, 4L);
        Assertions.assertThrows(IllegalArgumentException.class, () -> new StorageWithdrawalRequest(target, previous, item, 1));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new StorageWithdrawalRequest(target, elsewhere, item, 1));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new StorageWithdrawalRequest(target, stamp, item, 0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new StorageWithdrawalRequest(target, stamp, item, -1));
    }

    @Test
    void itemKeyAndFluidKeyCompareExactNbtDigests() {
        NbtDigest nbtA = new NbtDigest("hash-a", "{tag:1}");
        NbtDigest nbtB = new NbtDigest("hash-b", "{tag:2}");

        ItemKey plain = new ItemKey("minecraft:iron_ingot", 0);
        ItemKey withEmptyNbt = new ItemKey("minecraft:iron_ingot", 0, NbtDigest.EMPTY);
        ItemKey withA = new ItemKey("minecraft:iron_ingot", 0, nbtA);
        ItemKey withB = new ItemKey("minecraft:iron_ingot", 0, nbtB);

        Assertions.assertEquals(plain, withEmptyNbt);
        Assertions.assertNotEquals(plain, withA);
        Assertions.assertNotEquals(withA, withB);

        FluidKey waterPlain = new FluidKey("water");
        FluidKey waterNbt = new FluidKey("water", nbtA);
        Assertions.assertNotEquals(waterPlain, waterNbt);
    }

    @Test
    void slotSnapshotStrictlySeparatesUnknownEmptyZeroAndOccupied() {
        ItemKey key = new ItemKey("minecraft:stone", 0);

        SlotSnapshot unknown = SlotSnapshot.unknown(0);
        SlotSnapshot empty = SlotSnapshot.empty(0);
        SlotSnapshot zero = SlotSnapshot.zeroQuantity(0, key);
        SlotSnapshot occupied = SlotSnapshot.occupied(0, key, 16L);

        Assertions.assertEquals(SlotPresence.UNKNOWN, unknown.presence());
        Assertions.assertFalse(unknown.isKnown());
        Assertions.assertEquals(SlotPresence.EMPTY, empty.presence());
        Assertions.assertTrue(empty.isKnown());
        Assertions.assertEquals(SlotPresence.ZERO_QUANTITY, zero.presence());
        Assertions.assertEquals(0L, zero.count());
        Assertions.assertEquals(SlotPresence.OCCUPIED, occupied.presence());
        Assertions.assertEquals(16L, occupied.count());

        Assertions.assertThrows(IllegalArgumentException.class, () -> SlotSnapshot.occupied(0, key, 0L));
        Assertions.assertThrows(IllegalArgumentException.class, () -> SlotSnapshot.empty(-1));
    }

    @Test
    void actionRequestValidatesModeEvidenceAndDefensivelyCopiesInputs() {
        SessionId session = new SessionId("sess-1");
        DimensionId dim = new DimensionId(0);
        ResourceKey targetRes = new ResourceKey("container", dim, "10,64,20");
        ResourceKey extraRes = new ResourceKey("container", dim, "11,64,20");
        TargetRef target = new TargetRef(session, dim, new BlockPos3(10, 64, 20), "main", 1L, targetRes);
        TaskId taskId = new TaskId("task-1");
        ContainerSessionId containerSession = new ContainerSessionId(taskId, target, 4, 1L);

        Set<ResourceKey> mutableResources = new HashSet<ResourceKey>();
        mutableResources.add(extraRes);
        Map<String, String> mutableParams = new HashMap<String, String>();
        mutableParams.put("slot", "0");

        EvidenceRequirement reqEvidence = new EvidenceRequirement(
            Collections.singleton("allowedToWork"),
            3000L,
            TelemetrySource.CONTAINER_SYNC,
            true);

        ActionRequest req = new ActionRequest(
            new ActionId("act-1"),
            taskId,
            TaskGeneration.INITIAL,
            new StepId("step-1"),
            "test-plugin",
            ActionKind.CONTAINER_CLICK,
            ExecutionMode.ATOMIC_PERMIT,
            target,
            AccessCapability.EXTRACT,
            containerSession,
            reqEvidence,
            mutableResources,
            mutableParams,
            1_000_000L);

        mutableResources.clear();
        mutableParams.put("slot", "99");

        Assertions.assertTrue(req.requiredResources().contains(targetRes));
        Assertions.assertTrue(req.requiredResources().contains(extraRes));
        Assertions.assertEquals(containerSession, req.containerSessionId().get());
        Assertions.assertEquals(reqEvidence, req.evidenceRequirement());
        Assertions.assertEquals("0", req.parameters().get("slot"));
        Assertions.assertThrows(
            UnsupportedOperationException.class,
            () -> req.parameters().put("hack", "true"));

        // Mismatched ActionKind vs ExecutionMode must fail
        Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> new ActionRequest(
                new ActionId("act-bad-mode"),
                taskId,
                TaskGeneration.INITIAL,
                new StepId("step-1"),
                "test-plugin",
                ActionKind.OPEN_CONTAINER,
                ExecutionMode.CONTINUOUS_LEASE,
                target,
                AccessCapability.OPEN,
                null,
                EvidenceRequirement.NONE,
                null,
                null,
                1_000_000L));

        // ACTIVE_PROBE must never allow recursive auto-refresh probes (A05)
        Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> new ActionRequest(
                new ActionId("act-bad-probe"),
                taskId,
                TaskGeneration.INITIAL,
                new StepId("step-1"),
                "test-plugin",
                ActionKind.ACTIVE_PROBE,
                ExecutionMode.ATOMIC_PERMIT,
                target,
                AccessCapability.VIEW,
                null,
                reqEvidence,
                null,
                null,
                1_000_000L));
    }

    @Test
    void confirmedOutcomePreservesWindowIdentityAndDistinguishesReusedWindowIds() {
        DimensionId dim = new DimensionId(0);
        ResourceKey resource = new ResourceKey("container", dim, "10,64,20");
        TargetRef target = new TargetRef(new SessionId("session"), dim, new BlockPos3(10, 64, 20), null, 1L, resource);
        TaskId task = new TaskId("task");
        ContainerSessionId window = new ContainerSessionId(task, target, 3, 1L);
        ActionId action = new ActionId("open");
        Set<ResourceKey> resources = new HashSet<ResourceKey>(Collections.singleton(resource));
        ActionOutcome outcome = new ActionOutcome(
            action, ActionOutcomeState.CONFIRMED, "OK", "", 1L, resources, 100L, window);
        resources.clear();

        Assertions.assertEquals(window, outcome.containerSessionId().get());
        Assertions.assertEquals(Collections.singleton(resource), outcome.affectedResources());
        Assertions.assertThrows(UnsupportedOperationException.class, () -> outcome.affectedResources().clear());
        ActionOutcome same = new ActionOutcome(
            action, ActionOutcomeState.CONFIRMED, "OK", "", 1L, Collections.singleton(resource), 100L,
            new ContainerSessionId(task, target, 3, 1L));
        Assertions.assertEquals(outcome, same);
        Assertions.assertEquals(outcome.hashCode(), same.hashCode());
        Assertions.assertNotEquals(outcome, new ActionOutcome(
            action, ActionOutcomeState.CONFIRMED, "OK", "", 1L, Collections.singleton(resource), 100L,
            new ContainerSessionId(task, target, 3, 2L)));
        ActionOutcome withoutWindow = new ActionOutcome(
            action, ActionOutcomeState.CONFIRMED, "OK", "", 1L, Collections.singleton(resource), 100L);
        Assertions.assertFalse(withoutWindow.containerSessionId().isPresent());
        Assertions.assertNotEquals(outcome, withoutWindow);
    }

    @Test
    void unconfirmedOutcomesRejectWindowIdentityAndRemainValidWithoutIt() {
        DimensionId dim = new DimensionId(0);
        ResourceKey resource = new ResourceKey("container", dim, "10,64,20");
        TargetRef target = new TargetRef(new SessionId("session"), dim, new BlockPos3(10, 64, 20), null, 1L, resource);
        ContainerSessionId window = new ContainerSessionId(new TaskId("task"), target, 3, 1L);
        for (ActionOutcomeState state : ActionOutcomeState.values()) {
            if (state == ActionOutcomeState.CONFIRMED) {
                continue;
            }
            ActionId action = new ActionId(state.name());
            Assertions.assertThrows(IllegalArgumentException.class, () -> new ActionOutcome(
                action, state, "", "", 0L, Collections.singleton(resource), 100L, window), state.name());
            ActionOutcome outcome = new ActionOutcome(action, state, "", "", 0L, Collections.singleton(resource), 100L);
            Assertions.assertFalse(outcome.containerSessionId().isPresent(), state.name());
        }
    }

    @Test
    void fieldSnapshotRequestSupportsStructuredPlayerWindowAndDeferredSupplement() {
        SessionId session = new SessionId("sess-1");
        DimensionId dim = new DimensionId(0);
        BlockPos3 pos = new BlockPos3(10, 64, 20);
        SnapshotStamp stamp = new SnapshotStamp(session, dim, TelemetrySource.CLIENT_WORLD, 1000L, 10L, 1L);
        TargetRef target = new TargetRef(session, dim, pos, null, 1L, new ResourceKey("block", dim, "10,64,20"));
        ContainerSessionId winSession = new ContainerSessionId(new TaskId("task-1"), target, 3, 1L);

        PlayerFieldState playerState = new PlayerFieldState(
            dim,
            pos,
            10.5,
            64.0,
            20.5,
            90.0f,
            0.0f,
            0,
            Collections.singletonList(SlotSnapshot.empty(0)),
            Collections.singletonList(SlotSnapshot.empty(0)),
            SlotSnapshot.empty(0));

        OpenWindowFieldState windowState = new OpenWindowFieldState(
            winSession,
            3,
            "net.minecraft.inventory.ContainerChest",
            Collections.singletonList(SlotSnapshot.empty(0)));

        FieldSnapshotRequest snapshot = FieldSnapshotRequest.builder("snap-1", stamp, "GATE_REJECT")
            .taskId(new TaskId("task-1"))
            .targetRef(target)
            .playerState(playerState)
            .openWindowState(windowState)
            .captureDurationNanos(6_000_000L)
            .degradedSampling(true)
            .deferredSupplementWindow(6_000_000L, 12_000_000L)
            .build();

        Assertions.assertTrue(snapshot.playerState().isPresent());
        Assertions.assertTrue(snapshot.openWindowState().isPresent());
        Assertions.assertTrue(snapshot.degradedSampling());
        Assertions.assertEquals(Long.valueOf(12_000_000L), snapshot.deferredSupplementEndNanos().get());

        Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> FieldSnapshotRequest.builder("snap-bad", stamp, "GATE_REJECT")
                .deferredSupplementWindow(20L, 10L)
                .build());
    }

    @Test
    void costVectorComparesLexicographicallyAndRejectsUnitMismatch() {
        CostVector preferred = new CostVector(Arrays.asList(
            new CostComponent("priority", "rank", 0.0),
            new CostComponent("deficit", "count", 2.0)));
        CostVector worse = new CostVector(Arrays.asList(
            new CostComponent("priority", "rank", 0.0),
            new CostComponent("deficit", "count", 5.0)));
        CostVector mismatchedUnit = new CostVector(Arrays.asList(
            new CostComponent("priority", "rank", 0.0),
            new CostComponent("deficit", "mb", 1.0)));

        Assertions.assertTrue(preferred.compareTo(worse) < 0);
        Assertions.assertThrows(IllegalArgumentException.class, () -> preferred.compareTo(mismatchedUnit));
    }

    @Test
    void evidenceSnapshotStampAndTopologyEnforceInvariants() {
        EvidenceValue<Boolean> unknown = EvidenceValue.unknown("not_probed");
        EvidenceValue<Boolean> na = EvidenceValue.notApplicable("idle");
        Assertions.assertEquals(EvidenceState.UNKNOWN, unknown.state());
        Assertions.assertTrue(na.isNotApplicable());

        SnapshotStamp stamp = new SnapshotStamp(
            new SessionId("s-1"),
            new DimensionId(0),
            TelemetrySource.CLIENT_WORLD,
            1_000_000_000L,
            42L,
            3L);
        Assertions.assertEquals(250L, stamp.freshnessMs(1_250_000_000L));
        Assertions.assertEquals(0L, stamp.freshnessMs(500_000_000L));

        BlockPos3 solidPos = new BlockPos3(1, 64, 1);
        BlockPos3 unloadedPos = new BlockPos3(16, 64, 1);
        Map<BlockPos3, BlockTopologyState> cells = new HashMap<BlockPos3, BlockTopologyState>();
        cells.put(solidPos, BlockTopologyState.SOLID);
        Set<BlockPos3> unloaded = new HashSet<BlockPos3>();
        unloaded.add(unloadedPos);

        SparseTopologySnapshot topology = new SparseTopologySnapshot(
            stamp,
            new BlockPos3(0, 60, 0),
            new BlockPos3(16, 70, 16),
            cells,
            unloaded,
            false);

        Assertions.assertEquals(BlockTopologyState.SOLID, topology.stateAt(solidPos));
        Assertions.assertEquals(BlockTopologyState.UNLOADED, topology.stateAt(unloadedPos));
        Assertions.assertEquals(BlockTopologyState.AIR, topology.stateAt(solidPos.offset(BlockFace.UP)));
    }

    @Test
    void monotonicVersionsAndGateDecisionsValidateRules() {
        AsyncRequestVersion v1 = AsyncRequestVersion.INITIAL;
        AsyncRequestVersion v2 = v1.next();
        Assertions.assertTrue(v1.isStaleComparedTo(v2));
        Assertions.assertFalse(v2.isStaleComparedTo(v1));

        GateReason reason = new GateReason(GateId.G02, "ACCESS_DENIED", "denied", null);
        GateDecision rejected = GateDecision.reject(GateId.G02, Arrays.asList(GateId.G01), reason);
        Assertions.assertEquals(GateDecisionStatus.REJECT, rejected.status());
        Assertions.assertFalse(rejected.isAllowed());

        DiagnosticsEvent event = DiagnosticsEvent.builder("evt-1", "platform-runtime", DiagCategory.GATE_REJECT, DiagSeverity.WARN)
            .sequenceNumber(1L)
            .reasonCode("ACCESS_DENIED")
            .build();
        Assertions.assertEquals(DiagnosticsEvent.CURRENT_SCHEMA_VERSION, event.schemaVersion());
        Assertions.assertEquals(DiagCategory.GATE_REJECT, event.category());
    }
}
