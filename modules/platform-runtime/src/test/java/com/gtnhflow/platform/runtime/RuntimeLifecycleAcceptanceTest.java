package com.gtnhflow.platform.runtime;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateDecisionStatus;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.api.publicapi.service.SessionLifecycleListener;
import com.gtnhflow.api.publicapi.task.FlowPlugin;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.api.publicapi.ui.UiViewFactory;
import com.gtnhflow.api.publicapi.ui.UiViewHandle;

/**
 * Simulation acceptance tests for R01, R02, R03, R04, B03, plus Config/I18n/Shortcuts
 * (docs/ACCEPTANCE.md).
 */
final class RuntimeLifecycleAcceptanceTest {

    @Test
    void r01SystemStopCancelsButExplicitPausePreservesQueuedMovingAndPendingTasks() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        TargetRef t1 = h.registerTarget(
            new BlockPos3(1, 64, 1), 1L, new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "1,64,1"));
        TargetRef t2 = h.registerTarget(
            new BlockPos3(2, 64, 1), 1L, new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "2,64,1"));
        TargetRef t3 = h.registerTarget(
            new BlockPos3(3, 64, 1), 1L, new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "3,64,1"));

        // Task A: Moving via continuous lease
        TaskId moveTask = new TaskId("t-moving");
        h.runtime.taskKernel().submitTask(singleActionTask(moveTask, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-move", moveTask, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.MOVE_TO_TARGET, t1, AccessCapability.VIEW, null,
                EvidenceRequirement.NONE, null, null, 0L))));

        // Task B: Atomic click awaiting confirmation (PENDING)
        h.motor.immediateAtomicState = ActionOutcomeState.PENDING;
        TaskId clickTask = new TaskId("t-pending-click");
        h.runtime.taskKernel().submitTask(singleActionTask(clickTask, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-click-pending", clickTask, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.CONTAINER_CLICK, t2, AccessCapability.EXTRACT, null,
                EvidenceRequirement.NONE, null, null, 0L))));

        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.motor.startedLeases.size());
        Assertions.assertEquals(1, h.motor.executedPermits.size());

        // Task C: Still QUEUED (submitted after tick)
        TaskId queuedTask = new TaskId("t-queued");
        h.runtime.taskKernel().submitTask(singleActionTask(queuedTask, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-queued", queuedTask, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, t3, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));

        // Simulate catastrophic diagnostics write failure — emergency stop MUST STILL succeed!
        h.diagnostics.health = new DiagnosticsHealthSnapshot(
            DiagnosticsHealthState.WRITE_FAILED, 100, 100, 5L, "disk-full");
        h.diagnostics.throwOnRecord = true;
        h.diagnostics.throwOnArchiveClose = true;

        h.runtime.taskKernel().triggerEmergencyStop("user hit End key");

        Assertions.assertTrue(h.runtime.taskKernel().isEmergencyStopped());
        Assertions.assertFalse(h.motor.releasedInputReasons.isEmpty(), "Simulated inputs must release immediately");
        Assertions.assertEquals(0, h.runtime.runtimePermitIssuer().activeLeaseCount());
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        Assertions.assertEquals(TaskState.CANCELLED, h.runtime.taskKernel().taskSnapshot(queuedTask).get().state());
        Assertions.assertEquals(TaskState.CANCELLED, h.runtime.taskKernel().taskSnapshot(moveTask).get().state());
        Assertions.assertEquals(TaskState.CANCELLED, h.runtime.taskKernel().taskSnapshot(clickTask).get().state());

        // PENDING click preserved reconciliation state via precise ResourceKey restriction (ONLY t2!).
        List<UnresolvedRestriction> restrictions = h.runtime.taskKernel().unresolvedRestrictions();
        Assertions.assertEquals(1, restrictions.size());
        Assertions.assertEquals(t2.resourceKey(), restrictions.get(0).resourceKey());

        // Late receipt for the interrupted click MUST NOT revive the cancelled task.
        h.diagnostics.throwOnRecord = false;
        h.diagnostics.throwOnArchiveClose = false;
        h.diagnostics.health = new DiagnosticsHealthSnapshot(DiagnosticsHealthState.HEALTHY, 0, 100, 0L, "");
        h.motor.listener.onAtomicExecutionReport(new MotorExecutionReport(
            new ActionId("act-click-pending"),
            ActionOutcomeState.CONFIRMED,
            "LATE_S32",
            "Late confirmation",
            1L,
            null,
            Collections.<SlotSnapshot>emptyList(),
            Collections.<SlotSnapshot>emptyList(),
            Collections.singleton(t2.resourceKey()),
            false,
            h.clock.monotonicNanos()));
        Assertions.assertEquals(TaskState.CANCELLED, h.runtime.taskKernel().taskSnapshot(clickTask).get().state());

        // Reset emergency stop requires non-blank note and NEVER auto-resumes revoked tasks.
        Assertions.assertFalse(h.runtime.taskKernel().resetEmergencyStop("   "));
        Assertions.assertTrue(h.runtime.taskKernel().isEmergencyStopped());
        Assertions.assertTrue(h.runtime.taskKernel().resetEmergencyStop("player verified safe"));
        Assertions.assertFalse(h.runtime.taskKernel().isEmergencyStopped());

        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.motor.executedPermits.size(), "Revoked tasks must never auto-resume");

        // Now verify player pause on queued, moving, and pending-click tasks.
        h.runtime.taskKernel().reconcileAndClearRestriction(t2.resourceKey(), "cleared before pause test");
        TaskId tPausedMove = new TaskId("t-pause-move");
        h.runtime.taskKernel().submitTask(singleActionTask(tPausedMove, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-pause-move", tPausedMove, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.MOVE_TO_TARGET, t1, AccessCapability.VIEW, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        TaskId tPausedClick = new TaskId("t-pause-click");
        h.runtime.taskKernel().submitTask(singleActionTask(tPausedClick, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-pause-click", tPausedClick, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.CONTAINER_CLICK, t2, AccessCapability.EXTRACT, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();

        TaskId tPausedQueued = new TaskId("t-pause-queued");
        h.runtime.taskKernel().submitTask(singleActionTask(tPausedQueued, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-pause-queued", tPausedQueued, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, t3, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));

        int releasesBefore = h.motor.releasedInputReasons.size();
        h.runtime.runtimeTaskKernel().pauseAllByPlayer();
        Assertions.assertTrue(h.motor.releasedInputReasons.size() > releasesBefore);
        Assertions.assertEquals(TaskState.PAUSED, h.runtime.taskKernel().taskSnapshot(tPausedMove).get().state());
        Assertions.assertEquals(TaskState.PAUSED, h.runtime.taskKernel().taskSnapshot(tPausedClick).get().state());
        Assertions.assertEquals(TaskState.PAUSED, h.runtime.taskKernel().taskSnapshot(tPausedQueued).get().state());
        Assertions.assertEquals(1, h.runtime.taskKernel().unresolvedRestrictions().size());
        Assertions.assertEquals(t2.resourceKey(), h.runtime.taskKernel().unresolvedRestrictions().get(0).resourceKey());

        // Late receipt after player pause must not revive task; duplicate receipt ignored.
        MotorExecutionReport latePausedReceipt = new MotorExecutionReport(
            new ActionId("act-pause-click"),
            ActionOutcomeState.CONFIRMED,
            "LATE_S32",
            "Late receipt after pause",
            1L,
            null,
            Collections.<SlotSnapshot>emptyList(),
            Collections.<SlotSnapshot>emptyList(),
            Collections.singleton(t2.resourceKey()),
            false,
            h.clock.monotonicNanos());
        h.motor.listener.onAtomicExecutionReport(latePausedReceipt);
        h.motor.listener.onAtomicExecutionReport(latePausedReceipt);
        Assertions.assertEquals(TaskState.PAUSED, h.runtime.taskKernel().taskSnapshot(tPausedClick).get().state());
        h.runtime.onClientTick();
        Assertions.assertEquals(TaskState.PAUSED, h.runtime.taskKernel().taskSnapshot(tPausedQueued).get().state());
        Assertions.assertFalse(h.runtime.taskKernel().isEmergencyStopped());
    }

    @Test
    void r02PauseResumeUsesNewGenerationAndUnknownRestrictionIsolatesSingleResourceUntilCleared() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        ResourceKey resA = new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "10,64,10");
        ResourceKey resB = new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "20,64,20");
        TargetRef targetA = h.registerTarget(new BlockPos3(10, 64, 10), 1L, resA);
        TargetRef targetB = h.registerTarget(new BlockPos3(20, 64, 20), 1L, resB);

        // 1. Pause -> revoke permission -> resume allocates generation 2 and re-runs full G01-G07!
        AtomicInteger attemptCounter = new AtomicInteger(0);
        TaskId tPause = new TaskId("t-pause-resume");
        h.runtime.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(
            tPause,
            RuntimeTestHarness.DEFAULT_PLUGIN_ID,
            Collections.singleton(resA),
            Collections.<GateCheck>emptyList(),
            view -> {
                int idx = attemptCounter.incrementAndGet();
                return Optional.of(RuntimeTestHarness.atomicRequest(
                    "act-pr-" + idx, tPause, view.generation(), "s" + idx, RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                    ActionKind.OPEN_CONTAINER, targetA, AccessCapability.OPEN, null,
                    EvidenceRequirement.NONE, null, null, 0L));
            }));

        h.runtime.onClientTick();
        Assertions.assertEquals(TaskGeneration.INITIAL, h.runtime.taskKernel().taskSnapshot(tPause).get().generation());
        Assertions.assertEquals(1, h.motor.executedPermits.size());

        h.runtime.taskKernel().pauseTask(tPause, "user paused");
        Assertions.assertEquals(TaskState.PAUSED, h.runtime.taskKernel().taskSnapshot(tPause).get().state());
        // Revoke permission while paused!
        h.perception.putAccess(targetA, AccessCapability.OPEN, false, "PAUSED_REVOKED");

        h.runtime.taskKernel().resumeTask(tPause);
        TaskSnapshot resumedSnap = h.runtime.taskKernel().taskSnapshot(tPause).get();
        Assertions.assertEquals(TaskState.RUNNING, resumedSnap.state());
        Assertions.assertEquals(new TaskGeneration(2L), resumedSnap.generation());

        h.runtime.onClientTick();
        GateDecision postResumeDecision = h.runtime.runtimeTaskKernel().lastGateDecision(tPause).get();
        Assertions.assertEquals(GateDecisionStatus.REJECT, postResumeDecision.status());
        Assertions.assertEquals(GateId.G02, postResumeDecision.decidedAtGate());
        Assertions.assertEquals("ACCESS_DENIED", postResumeDecision.reason().get().reasonCode());
        Assertions.assertEquals(1, h.motor.executedPermits.size());
        h.runtime.taskKernel().cancelTask(tPause, "cleanup");
        h.perception.putAccess(targetA, AccessCapability.OPEN, true, "OK");

        // 2. Single resource ends in UNKNOWN -> blocks ONLY resA; unrelated resB runs cleanly!
        h.motor.immediateAtomicState = ActionOutcomeState.UNKNOWN;
        TaskId tUnknown = new TaskId("t-unknown-a");
        h.runtime.taskKernel().submitTask(singleActionTask(tUnknown, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-unk-a", tUnknown, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.CONTAINER_CLICK, targetA, AccessCapability.EXTRACT, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();

        Assertions.assertEquals(TaskState.RECONCILING, h.runtime.taskKernel().taskSnapshot(tUnknown).get().state());
        Assertions.assertEquals(1, h.runtime.taskKernel().unresolvedRestrictions().size());
        Assertions.assertEquals(resA, h.runtime.taskKernel().unresolvedRestrictions().get(0).resourceKey());

        // Another task targeting resA is rejected at G03 UNRESOLVED_EFFECT.
        h.motor.immediateAtomicState = ActionOutcomeState.CONFIRMED;
        TaskId tBlockedA = new TaskId("t-blocked-a");
        h.runtime.taskKernel().submitTask(singleActionTask(tBlockedA, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-blk-a", tBlockedA, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, targetA, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(
            "UNRESOLVED_EFFECT",
            h.runtime.runtimeTaskKernel().lastGateDecision(tBlockedA).get().reason().get().reasonCode());

        // Unrelated resB runs with zero interference!
        TaskId tFreeB = new TaskId("t-free-b");
        int permitsBeforeB = h.motor.executedPermits.size();
        h.runtime.taskKernel().submitTask(singleActionTask(tFreeB, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-free-b", tFreeB, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, targetB, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(permitsBeforeB + 1, h.motor.executedPermits.size());

        // Clear resA via explicit runtime command -> resA becomes usable again!
        Assertions.assertTrue(h.runtime.taskKernel().reconcileAndClearRestriction(resA, "player confirmed contents"));
        Assertions.assertTrue(h.runtime.taskKernel().unresolvedRestrictions().isEmpty());

        TaskId tRetryA = new TaskId("t-retry-a");
        h.runtime.taskKernel().submitTask(singleActionTask(tRetryA, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-retry-a", tRetryA, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, targetA, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(permitsBeforeB + 2, h.motor.executedPermits.size());
    }

    @Test
    void r02InventorySnapshotsCannotProveTheOutcomeOfAnUnknownClick() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        ResourceKey resB = new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "20,64,20");
        BlockPos3 pos = new BlockPos3(20, 64, 20);
        TargetRef targetB = h.registerTarget(pos, 1L, resB);
        SlotSnapshot occupied = SlotSnapshot.occupied(0, new ItemKey("test:item", 0), 8L);
        ContainerInventorySnapshot before = inventorySync(h, targetB, 1L, occupied);
        h.clock.advanceMs(50);
        h.motor.immediateAtomicState = ActionOutcomeState.UNKNOWN;
        TaskId tSyncUnknown = new TaskId("t-sync-unknown");
        h.runtime.taskKernel().submitTask(singleActionTask(tSyncUnknown, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-sync-unk", tSyncUnknown, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.CONTAINER_CLICK, targetB, AccessCapability.EXTRACT, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.runtime.taskKernel().unresolvedRestrictions().size());

        // Untrusted HOLO_CACHE cannot auto-clear restriction.
        ContainerInventorySnapshot holoSnap = new ContainerInventorySnapshot(
            targetB,
            new SnapshotStamp(h.activeSession, RuntimeTestHarness.OVERWORLD, TelemetrySource.HOLO_CACHE,
                h.clock.monotonicNanos(), h.clock.clientTick(), 1L),
            false,
            Collections.<SlotSnapshot>emptyList(),
            Collections.<FluidSlotSnapshot>emptyList());
        h.clock.advanceMs(50);
        TargetRef replacement = new TargetRef(h.activeSession, RuntimeTestHarness.OVERWORLD, pos, null, 2L, resB);
        TargetRef old = new TargetRef(new SessionId("previous"), RuntimeTestHarness.OVERWORLD, pos, null, 1L, resB);
        ResourceKey other = new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "21,64,20");
        TargetRef adjacent = h.registerTarget(new BlockPos3(21, 64, 20), 1L, other);
        ContainerInventorySnapshot fresh = inventorySync(h, targetB, 4L, occupied);
        ContainerInventorySnapshot unordered = new ContainerInventorySnapshot(
            targetB, fresh.stamp(), false, fresh.itemSlots(), fresh.fluidSlots());
        UnresolvedRestriction original = h.runtime.taskKernel().unresolvedRestrictions().get(0);
        assertSyncRejected(h, resB, holoSnap, "UNTRUSTED_SOURCE");
        assertSyncRejected(h, resB, unordered, "UNTRUSTED_SLOT_ORDER");
        assertSyncRejected(h, resB, inventorySync(h, targetB, 2L), "EMPTY_SNAPSHOT");
        assertSyncRejected(h, resB, before, "STALE_SNAPSHOT");
        assertSyncRejected(h, resB, inventorySync(h, old, 3L, occupied), "SESSION_MISMATCH");
        assertSyncRejected(h, resB, inventorySync(h, adjacent, 3L, occupied), "RESOURCE_MISMATCH");
        assertSyncRejected(h, resB, inventorySync(h, replacement, 3L, occupied), "MISSING_EFFECT_PROOF");
        assertSyncRejected(h, resB, fresh, "MISSING_EFFECT_PROOF");
        assertSyncRejected(h, resB, inventorySync(h, targetB, 5L, SlotSnapshot.empty(0)), "MISSING_EFFECT_PROOF");
        Assertions.assertEquals(Collections.singletonList(original), h.runtime.taskKernel().unresolvedRestrictions());

        TaskId blocked = new TaskId("blocked-after-sync");
        h.runtime.taskKernel().submitTask(singleActionTask(blocked, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "blocked-click", blocked, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.CONTAINER_CLICK, targetB, AccessCapability.EXTRACT, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        GateDecision decision = h.runtime.runtimeTaskKernel().lastGateDecision(blocked).get();
        Assertions.assertEquals(GateId.G03, decision.decidedAtGate());
        Assertions.assertEquals("UNRESOLVED_EFFECT", decision.reason().get().reasonCode());
        Assertions.assertEquals(1, h.motor.executedPermits.size());
        Assertions.assertFalse(h.runtime.taskKernel().reconcileAndClearRestriction(resB, " "));
        Assertions.assertTrue(h.runtime.taskKernel().reconcileAndClearRestriction(resB, "player checked"));
        Assertions.assertTrue(h.runtime.taskKernel().unresolvedRestrictions().isEmpty());
        assertSyncRejected(h, resB, fresh, "NO_RESTRICTION");
    }

    private static void assertSyncRejected(
        RuntimeTestHarness h, ResourceKey key, ContainerInventorySnapshot snapshot, String reason) {
        h.diagnostics.clearEvents();
        Assertions.assertFalse(h.runtime.runtimeTaskKernel().reconcileRestrictionWithTrustedSync(key, snapshot));
        Assertions.assertEquals(1, h.diagnostics.events.size());
        Assertions.assertEquals("RESTRICTION_SYNC_" + reason, h.diagnostics.events.get(0).reasonCode());
        Assertions.assertTrue(h.diagnostics.events.get(0).message().startsWith("拒绝自动解除未决限制"));
        Assertions.assertEquals("NO_RESTRICTION".equals(reason) ? null : "act-sync-unk",
            h.diagnostics.events.get(0).details().get("originActionId"));
    }

    private static ContainerInventorySnapshot inventorySync(
        RuntimeTestHarness h, TargetRef target, long version, SlotSnapshot... slots) {
        return new ContainerInventorySnapshot(
            target,
            new SnapshotStamp(h.activeSession, RuntimeTestHarness.OVERWORLD, TelemetrySource.CONTAINER_SYNC,
                h.clock.monotonicNanos(), h.clock.clientTick(), version),
            true, Arrays.asList(slots), Collections.<FluidSlotSnapshot>emptyList());
    }

    @Test
    void r03SessionTransitionsInvalidateOldStateWorldsDoNotCollideAndPluginUninstallPreservesConfig() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        List<String> sessionEvents = new ArrayList<String>();
        h.runtime.sessionManager().addListener(new SessionLifecycleListener() {

            @Override
            public void onSessionStarted(SessionId sessionId, DimensionId dimensionId, long epochMillis) {
                sessionEvents.add("START:" + sessionId.value() + ":" + dimensionId.value());
            }

            @Override
            public void onSessionInvalidated(SessionId previousSessionId, String reason, long epochMillis) {
                sessionEvents.add("INVALIDATE:" + previousSessionId.value() + ":" + reason);
            }
        });

        SessionId s1 = h.activeSession;
        AsyncRequestVersion v1 = AsyncRequestVersion.INITIAL;
        AsyncRequestVersion v2 = v1.next();
        Assertions.assertTrue(h.runtime.sessionManager().isAsyncResultValid(s1, v2, v2));
        Assertions.assertFalse(h.runtime.sessionManager().isAsyncResultValid(s1, v1, v2));

        // Start a moving lease in s1, then change dimension -> s1 invalidated, lease & inputs revoked!
        TargetRef target = h.registerTarget(
            new BlockPos3(4, 64, 4), 1L, new ResourceKey("block", RuntimeTestHarness.OVERWORLD, "4,64,4"));
        TaskId tDim = new TaskId("t-dim-move");
        h.runtime.taskKernel().submitTask(singleActionTask(tDim, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-dim-move", tDim, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.MOVE_TO_TARGET, target, AccessCapability.VIEW, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();

        SessionId s2 = h.switchDimension(new DimensionId(-1));
        Assertions.assertNotEquals(s1, s2);
        Assertions.assertFalse(h.runtime.sessionManager().isAsyncResultValid(s1, v2, v2));
        Assertions.assertEquals(TaskState.CANCELLED, h.runtime.taskKernel().taskSnapshot(tDim).get().state());
        Assertions.assertTrue(h.probePort.invalidatedForSessions.contains(s2));
        Assertions.assertTrue(h.diagnostics.closedWorldSessions.contains(s1));
        Assertions.assertTrue(h.diagnostics.openedWorldSessions.contains(s2));
        Assertions.assertTrue(sessionEvents.contains("INVALIDATE:" + s1.value() + ":DIMENSION_CHANGED"));
        Assertions.assertTrue(sessionEvents.contains("START:" + s2.value() + ":-1"));

        // Reconnect and player respawn each allocate strictly fresh SessionIds.
        SessionId s3 = h.runtime.sessionManager().onReconnected(RuntimeTestHarness.DEFAULT_WORLD, new DimensionId(0));
        SessionId s4 = h.runtime.sessionManager().onPlayerRespawned(new DimensionId(0));
        SessionId s5 = h.runtime.sessionManager().onPlayerEntityReplaced(new DimensionId(0));
        Set<SessionId> uniqueSessions = new LinkedHashSet<SessionId>(Arrays.asList(s1, s2, s3, s4, s5));
        Assertions.assertEquals(5, uniqueSessions.size());

        // Same-name different saves (distinct profileId) never collide in ScopedConfigService.
        WorldKey saveOne = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "MyWorld#1", "player-1");
        WorldKey saveTwo = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "MyWorld#2", "player-1");
        Map<String, String> entries1 = Collections.singletonMap("zoneMode", "strict");
        Map<String, String> entries2 = Collections.singletonMap("zoneMode", "relaxed");
        h.runtime.configService().write(new ConfigSnapshot(1, ConfigScope.WORLD_PROFILE, saveOne, "platform.zones", entries1));
        h.runtime.configService().write(new ConfigSnapshot(1, ConfigScope.WORLD_PROFILE, saveTwo, "platform.zones", entries2));
        Assertions.assertEquals(
            "strict",
            h.runtime.configService().read(ConfigScope.WORLD_PROFILE, saveOne, "platform.zones").entries().get("zoneMode"));
        Assertions.assertEquals(
            "relaxed",
            h.runtime.configService().read(ConfigScope.WORLD_PROFILE, saveTwo, "platform.zones").entries().get("zoneMode"));

        // Uninstalling a plugin preserves its PLUGIN_PROFILE untouched; reinstalling reads it back!
        Map<String, String> pluginData = Collections.singletonMap("profileFlag", "retained");
        h.runtime.configService().write(
            new ConfigSnapshot(1, ConfigScope.PLUGIN_PROFILE, saveOne, "removable-plugin", pluginData));
        RuntimeTestHarness.StubPlugin removable = h.registerSimplePlugin("removable-plugin");
        Assertions.assertTrue(h.runtime.pluginLifecycleHost().unregisterPlugin("removable-plugin"));
        Assertions.assertEquals(1, removable.disableCount);

        ConfigSnapshot afterUninstall = h.runtime.configService().read(
            ConfigScope.PLUGIN_PROFILE, saveOne, "removable-plugin");
        Assertions.assertEquals("retained", afterUninstall.entries().get("profileFlag"));

        // Reinstall and confirm persisted profile is intact.
        h.registerSimplePlugin("removable-plugin");
        Assertions.assertEquals(
            "retained",
            h.runtime.configService().read(ConfigScope.PLUGIN_PROFILE, saveOne, "removable-plugin")
                .entries().get("profileFlag"));

        // Verify I18nService & RuntimeShortcutRegistry basics.
        Assertions.assertEquals("zh_CN", h.runtime.i18nService().activeLocale());
        Assertions.assertTrue(h.runtime.i18nService().hasKey("gtnhflow.gate.G01"));
        h.runtime.runtimeI18nService().setActiveLocale("en_US");
        Assertions.assertTrue(h.runtime.i18nService().translate("gtnhflow.gate.G01").contains("Session"));
        h.runtime.shortcutRegistry().bind(RuntimeShortcutRegistry.ACTION_TOGGLE_PANEL, "KEY_F12");
        Assertions.assertEquals(
            "KEY_F12",
            h.runtime.shortcutRegistry().bindingFor(RuntimeShortcutRegistry.ACTION_TOGGLE_PANEL).get());
    }

    @Test
    void r04CanonicalizesDoubleChestLocksRejectsHalfProtectedPreventsPartialLockDeadlockAndBlocksLateRelease() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        ResourceKey canonicalDoubleChest = new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "double:10,64,10|11,64,10");
        BlockPos3 leftPos = new BlockPos3(10, 64, 10);
        BlockPos3 rightPos = new BlockPos3(11, 64, 10);

        // Two distinct block halves canonicalizing to the SAME ResourceKey!
        TargetRef leftHalf = new TargetRef(
            h.activeSession, RuntimeTestHarness.OVERWORLD, leftPos, null, 1L,
            new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "10,64,10"));
        TargetRef rightHalf = new TargetRef(
            h.activeSession, RuntimeTestHarness.OVERWORLD, rightPos, null, 1L,
            new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "11,64,10"));
        h.perception.putTarget(leftHalf);
        h.perception.putTarget(rightHalf);
        h.perception.putCanonicalResourceKey(RuntimeTestHarness.OVERWORLD, leftPos, canonicalDoubleChest);
        h.perception.putCanonicalResourceKey(RuntimeTestHarness.OVERWORLD, rightPos, canonicalDoubleChest);
        h.perception.putAccess(leftHalf, AccessCapability.OPEN, true, "OK");
        h.perception.putAccess(rightHalf, AccessCapability.OPEN, true, "OK");

        // 1. Contending on left & right halves of a double chest -> second task rejected with RESOURCE_BUSY!
        h.motor.immediateAtomicState = ActionOutcomeState.PENDING;
        TaskId tLeft = new TaskId("t-left-half");
        h.runtime.taskKernel().submitTask(singleActionTask(tLeft, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-left", tLeft, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, leftHalf, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.motor.executedPermits.size());

        TaskId tRight = new TaskId("t-right-half");
        h.runtime.taskKernel().submitTask(singleActionTask(tRight, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-right", tRight, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, rightHalf, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(
            "RESOURCE_BUSY",
            h.runtime.runtimeTaskKernel().lastGateDecision(tRight).get().reason().get().reasonCode());
        Assertions.assertEquals(1, h.motor.executedPermits.size());

        // Settle left half so lock releases cleanly.
        h.motor.listener.onAtomicExecutionReport(new MotorExecutionReport(
            new ActionId("act-left"),
            ActionOutcomeState.CONFIRMED,
            "OK",
            "",
            1L,
            null,
            Collections.<SlotSnapshot>emptyList(),
            Collections.<SlotSnapshot>emptyList(),
            Collections.singleton(canonicalDoubleChest),
            false,
            h.clock.monotonicNanos()));

        // 2. Half-protected double chest -> perception denies access for whole container -> G02 ACCESS_DENIED.
        h.perception.putAccess(leftHalf, AccessCapability.OPEN, false, "HALF_PROTECTED_DENY");
        h.perception.putAccess(rightHalf, AccessCapability.OPEN, false, "HALF_PROTECTED_DENY");
        TaskId tHalfProt = new TaskId("t-half-protected");
        h.runtime.taskKernel().submitTask(singleActionTask(tHalfProt, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-half-prot", tHalfProt, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, rightHalf, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(GateId.G02, h.runtime.runtimeTaskKernel().lastGateDecision(tHalfProt).get().decidedAtGate());
        Assertions.assertEquals(
            "ACCESS_DENIED",
            h.runtime.runtimeTaskKernel().lastGateDecision(tHalfProt).get().reason().get().reasonCode());

        // 3. Partial multi-lock conflict -> all-or-nothing acquisition leaves R2 completely free (no deadlock).
        ResourceKey r1 = new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "50,64,50");
        ResourceKey r2 = new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "51,64,50");
        ResourceLockHandle holdR1 = h.runtime.resourceLockManager()
            .tryAcquireGroup(new TaskId("owner-1"), TaskGeneration.INITIAL, Collections.singleton(r1))
            .handle().get();

        Set<ResourceKey> pair = new LinkedHashSet<ResourceKey>(Arrays.asList(r1, r2));
        ResourceLockManager.LockAcquireResult conflict = h.runtime.resourceLockManager()
            .tryAcquireGroup(new TaskId("owner-2"), TaskGeneration.INITIAL, pair);
        Assertions.assertFalse(conflict.isAcquired());
        Assertions.assertEquals(r1, conflict.conflictingResource().get());
        Assertions.assertFalse(
            h.runtime.resourceLockManager().currentHolder(r2).isPresent(),
            "Failed group lock must NEVER retain partial lock on r2");

        // Owner-3 can immediately acquire r2 without deadlock.
        ResourceLockHandle holdR2 = h.runtime.resourceLockManager()
            .tryAcquireGroup(new TaskId("owner-3"), TaskGeneration.INITIAL, Collections.singleton(r2))
            .handle().get();
        Assertions.assertTrue(h.runtime.resourceLockManager().isHandleActive(holdR2));

        // 4. Late release by old holder MUST NOT unlock new holder's lock!
        h.runtime.resourceLockManager().release(holdR1);
        ResourceLockHandle newHoldR1 = h.runtime.resourceLockManager()
            .tryAcquireGroup(new TaskId("owner-new"), TaskGeneration.INITIAL, Collections.singleton(r1))
            .handle().get();
        Assertions.assertFalse(
            h.runtime.resourceLockManager().release(holdR1),
            "Late release with stale LockHandle token must be a no-op");
        Assertions.assertTrue(
            h.runtime.resourceLockManager().isHandleActive(newHoldR1),
            "New holder's lock must remain intact after old holder's late release");
    }

    @Test
    void b03PluginUnregisterRemovesUiSlotsCancelsTasksInvalidatesRequestsAndExposesZeroInternalPorts() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        TargetRef target = h.registerTarget(
            new BlockPos3(8, 64, 8), 1L, new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "8,64,8"));

        String customPluginId = "b03-plugin";
        final FlowPluginContext[] captured = new FlowPluginContext[1];
        final UiEntryKey navEntryKey = new UiEntryKey(customPluginId, "main-nav");

        FlowPlugin testPlugin = new FlowPlugin() {

            @Override
            public String pluginId() {
                return customPluginId;
            }

            @Override
            public String displayNameKey() {
                return "plugin.b03";
            }

            @Override
            public void onEnable(FlowPluginContext context) {
                captured[0] = context;
                context.uiSlotRegistry().register(new UiSlotRegistration(
                    navEntryKey,
                    UiSlotKind.NAVIGATION,
                    "B03 Tab",
                    10,
                    new UiViewFactory() {

                        @Override
                        public UiViewHandle create(
                            com.gtnhflow.api.publicapi.ui.UiKit kit,
                            com.gtnhflow.api.publicapi.ui.UiCommandDispatcher dispatcher) {
                            return new UiViewHandle() {

                                @Override
                                public UiEntryKey entryKey() {
                                    return navEntryKey;
                                }

                                @Override
                                public void onDispose() {
                                    // No-op test view.
                                }
                            };
                        }
                    }));
            }

            @Override
            public void onDisable() {
                // Cleanup verified externally.
            }
        };

        h.runtime.pluginLifecycleHost().registerPlugin(testPlugin);
        h.runtime.actionSupportPolicy().registerPluginWhitelist(customPluginId, request -> Optional.empty());
        Assertions.assertTrue(h.runtime.pluginLifecycleHost().registeredPluginIds().contains(customPluginId));
        Assertions.assertEquals(1, h.uiSlots.entries(UiSlotKind.NAVIGATION).size());

        // Verify FlowPluginContext exposes ZERO api-internal types and cannot be downcast to internal ports!
        FlowPluginContext ctx = captured[0];
        Assertions.assertNotNull(ctx);
        Assertions.assertFalse(ctx.taskKernel() instanceof com.gtnhflow.api.internal.motor.MotorReportListener);
        Assertions.assertFalse(ctx.taskKernel() instanceof com.gtnhflow.api.internal.probe.ProbeCompletionListener);
        Assertions.assertFalse(ctx.taskKernel() instanceof com.gtnhflow.api.internal.permit.PermitIssuer);
        for (Method m : FlowPluginContext.class.getMethods()) {
            Assertions.assertFalse(
                m.getReturnType().getName().contains(".api.internal."),
                "FlowPluginContext must never expose api-internal type: " + m.getReturnType().getName());
        }

        // Verify runtime classes have zero non-final static fields or static service locators.
        for (Class<?> runtimeClass : Arrays.<Class<?>>asList(
            PlatformRuntime.class,
            RuntimeTaskKernel.class,
            GatePipeline.class,
            RuntimePermitIssuer.class,
            RuntimePluginHost.class)) {
            for (Field field : runtimeClass.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) && !field.isSynthetic()) {
                    Assertions.assertTrue(
                        Modifier.isFinal(field.getModifiers()),
                        "Static field must be final: " + runtimeClass.getName() + "." + field.getName());
                    Assertions.assertFalse(
                        Map.class.isAssignableFrom(field.getType())
                            || java.util.Collection.class.isAssignableFrom(field.getType()),
                        "Static collection/map forbidden: " + runtimeClass.getName() + "." + field.getName());
                }
            }
        }

        // Submit an active task from this plugin before unregistering.
        h.motor.immediateAtomicState = ActionOutcomeState.PENDING;
        TaskId pluginTask = new TaskId("t-b03-active");
        ctx.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(
            pluginTask,
            customPluginId,
            Collections.singleton(target.resourceKey()),
            Collections.<GateCheck>emptyList(),
            view -> Optional.of(RuntimeTestHarness.atomicRequest(
                "act-b03-1", pluginTask, view.generation(), "s1", customPluginId,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();

        // Unregister plugin -> UI slots removed, active task cancelled, plugin removed from host.
        Assertions.assertEquals(1, h.motor.executedPermits.size());
        Assertions.assertEquals(new ActionId("act-b03-1"), h.motor.executedPermits.get(0).actionId());
        Assertions.assertEquals(1, h.runtime.resourceLockManager().activeLockCount());
        Assertions.assertTrue(h.diagnostics.activeReservations.contains(new ActionId("act-b03-1")));
        Assertions.assertTrue(h.runtime.pluginLifecycleHost().unregisterPlugin(customPluginId));
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        Assertions.assertTrue(h.diagnostics.activeReservations.isEmpty());
        Assertions.assertEquals(1, h.runtime.taskKernel().unresolvedRestrictions().size());
        Assertions.assertFalse(h.runtime.pluginLifecycleHost().registeredPluginIds().contains(customPluginId));
        Assertions.assertTrue(h.uiSlots.entries(UiSlotKind.NAVIGATION).isEmpty(), "All plugin UI slots must be removed");
        Assertions.assertEquals(TaskState.CANCELLED, h.runtime.taskKernel().taskSnapshot(pluginTask).get().state());

        // Submitting a new task after unregister is rejected (CANCELLED with PLUGIN_UNREGISTERED).
        TaskId staleTask = new TaskId("t-b03-after-unregister");
        TaskSnapshot rejectedSnap = ctx.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(
            staleTask,
            customPluginId,
            null,
            Collections.<GateCheck>emptyList(),
            view -> Optional.of(RuntimeTestHarness.atomicRequest(
                "act-b03-2", staleTask, view.generation(), "s1", customPluginId,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        Assertions.assertEquals(TaskState.CANCELLED, rejectedSnap.state());
        Assertions.assertEquals("PLUGIN_UNREGISTERED", rejectedSnap.terminalReasonCode().get());
        Assertions.assertTrue(h.runtime.taskKernel().activeTasks().isEmpty());
    }

    @Test
    void b03OldRegistrationCannotSubmitOrControlTasksAfterReinstallEvenWithTheSamePluginObject() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        String id = "reload";
        RuntimeTestHarness.StubPlugin plugin = h.registerSimplePlugin(id);
        TaskKernel stale = plugin.capturedContext.taskKernel();
        Assertions.assertTrue(h.runtime.pluginLifecycleHost().unregisterPlugin(id));
        h.runtime.pluginLifecycleHost().registerPlugin(plugin);
        h.runtime.actionSupportPolicy().registerPluginWhitelist(id, request -> Optional.empty());
        TaskKernel current = plugin.capturedContext.taskKernel();
        TaskKernel foreign = h.registerSimplePlugin("foreign").capturedContext.taskKernel();
        TargetRef target = h.registerTarget(
            new BlockPos3(2, 64, 0), 1L, new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "2,64,0"));
        TaskId taskId = new TaskId("after-reload");
        RuntimeTestHarness.ScriptedTask task = new RuntimeTestHarness.ScriptedTask(taskId, id, null, null,
            view -> Optional.of(RuntimeTestHarness.atomicRequest("fresh", taskId, view.generation(), "s", id,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null, null, null, null, 0L)));

        Assertions.assertEquals("PLUGIN_UNREGISTERED", stale.submitTask(task).terminalReasonCode().get());
        Assertions.assertEquals("TASK_IDENTITY_MISMATCH", foreign.submitTask(task).terminalReasonCode().get());
        Assertions.assertFalse(h.runtime.taskKernel().taskSnapshot(taskId).isPresent());
        Assertions.assertEquals(TaskState.QUEUED, current.submitTask(task).state());
        current.pauseTask(taskId, "paused");
        stale.resumeTask(taskId);
        foreign.resumeTask(taskId);
        Assertions.assertEquals(TaskState.PAUSED, current.taskSnapshot(taskId).get().state());
        current.resumeTask(taskId);
        stale.pauseTask(taskId, "old");
        foreign.cancelTask(taskId, "foreign");
        stale.cancelTask(taskId, "old");
        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.motor.executedPermits.size());
        Assertions.assertEquals(taskId, h.motor.executedPermits.get(0).taskId());
        Assertions.assertEquals(7, h.diagnostics.gateRejectEvents().size());
    }

    @Test
    void b03OnlyPlayerCanResetEmergencyStopAndClearInterruptedResources() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        String id = "safety";
        TaskKernel old = h.registerSimplePlugin(id).capturedContext.taskKernel();
        h.runtime.pluginLifecycleHost().unregisterPlugin(id);
        TaskKernel current = h.registerSimplePlugin(id).capturedContext.taskKernel();
        TaskKernel platform = h.runtime.taskKernel();
        TargetRef target = h.registerTarget(
            new BlockPos3(1, 64, 0), 1L, new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "1,64,0"));
        TaskId taskId = new TaskId("in-flight");
        h.motor.immediateAtomicState = ActionOutcomeState.PENDING;
        current.submitTask(new RuntimeTestHarness.ScriptedTask(taskId, id, null, null,
            view -> Optional.of(RuntimeTestHarness.atomicRequest("pending", taskId, view.generation(), "s", id,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null, null, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.motor.executedPermits.size());
        current.triggerEmergencyStop("stop");
        Assertions.assertTrue(platform.isEmergencyStopped());
        Assertions.assertEquals(1, platform.unresolvedRestrictions().size());
        h.diagnostics.clearEvents();
        for (TaskKernel pluginView : Arrays.asList(old, current)) {
            Assertions.assertFalse(pluginView.resetEmergencyStop("confirmed"));
            Assertions.assertFalse(pluginView.reconcileAndClearRestriction(target.resourceKey(), "confirmed"));
        }
        Assertions.assertTrue(platform.isEmergencyStopped());
        Assertions.assertEquals(1, platform.unresolvedRestrictions().size());
        Assertions.assertEquals(4, h.diagnostics.gateRejectEvents().size());
        Assertions.assertTrue(h.diagnostics.gateRejectEvents().stream().allMatch(e ->
            "PLAYER_CONFIRMATION_REQUIRED".equals(e.reasonCode()) && id.equals(e.details().get("pluginId"))));
        Assertions.assertTrue(platform.resetEmergencyStop("player acknowledged"));
        Assertions.assertTrue(platform.reconcileAndClearRestriction(target.resourceKey(), "player checked"));
        Assertions.assertFalse(platform.isEmergencyStopped());
        Assertions.assertTrue(platform.unresolvedRestrictions().isEmpty());
        Assertions.assertEquals(TaskState.CANCELLED, platform.taskSnapshot(taskId).get().state());
    }

    private static RuntimeTestHarness.ScriptedTask singleActionTask(
        TaskId taskId,
        RuntimeTestHarness.ActionSupplier supplier) {
        AtomicInteger count = new AtomicInteger(0);
        return new RuntimeTestHarness.ScriptedTask(
            taskId,
            RuntimeTestHarness.DEFAULT_PLUGIN_ID,
            null,
            Collections.<GateCheck>emptyList(),
            view -> {
                if (count.getAndIncrement() == 0) {
                    return supplier.next(view);
                }
                return Optional.empty();
            });
    }
}
