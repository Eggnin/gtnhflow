package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.permit.LeaseRenewalStatus;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.service.SessionLifecycleListener;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Regression tests covering the 4 cross-review fixes in {@code platform-runtime}:
 * <ol>
 *   <li>Diagnostics budget reservation cleanup when PENDING atomic actions are interrupted.</li>
 *   <li>ControlLease renewal verifying true required capability and synchronously cleaning kernel state on revoke.</li>
 *   <li>Synchronous CONFIRMED ActiveProbePort dispatch settling cleanly without hanging pendingProbes.</li>
 *   <li>SessionManager deduplicating a DiagnosticsSink also registered as a SessionLifecycleListener.</li>
 * </ol>
 */
final class RuntimeReviewRegressionTest {

    @Test
    void interruptedPendingAtomicActionReleasesDiagnosticsReservationWithoutLateReceipt() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        h.motor.immediateAtomicState = ActionOutcomeState.PENDING;

        // 1. Emergency stop interruption
        TargetRef t1 = h.registerTarget(
            new BlockPos3(1, 64, 1), 1L, new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "1,64,1"));
        TaskId taskStop = new TaskId("t-pend-stop");
        h.runtime.taskKernel().submitTask(oneShotTask(taskStop, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-pend-stop", taskStop, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.CONTAINER_CLICK, t1, AccessCapability.EXTRACT, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertTrue(h.diagnostics.activeReservations.contains(new ActionId("act-pend-stop")));

        h.runtime.taskKernel().triggerEmergencyStop("stop pending");
        Assertions.assertTrue(
            h.diagnostics.activeReservations.isEmpty(),
            "Emergency stop must release PENDING atomic diagnostics reservation even if no late receipt arrives");
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        h.runtime.taskKernel().resetEmergencyStop("reset");
        h.runtime.taskKernel().reconcileAndClearRestriction(t1.resourceKey(), "cleared");

        // 2. Explicit task cancel interruption
        TaskId taskCancel = new TaskId("t-pend-cancel");
        h.runtime.taskKernel().submitTask(oneShotTask(taskCancel, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-pend-cancel", taskCancel, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.CONTAINER_CLICK, t1, AccessCapability.EXTRACT, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertTrue(h.diagnostics.activeReservations.contains(new ActionId("act-pend-cancel")));

        h.runtime.taskKernel().cancelTask(taskCancel, "user cancel");
        Assertions.assertTrue(
            h.diagnostics.activeReservations.isEmpty(),
            "cancelTask must release PENDING atomic diagnostics reservation");
        h.runtime.taskKernel().reconcileAndClearRestriction(t1.resourceKey(), "cleared");

        // 3. Player takeover interruption
        TaskId taskTakeover = new TaskId("t-pend-takeover");
        h.runtime.taskKernel().submitTask(oneShotTask(taskTakeover, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-pend-takeover", taskTakeover, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.CONTAINER_CLICK, t1, AccessCapability.EXTRACT, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertTrue(h.diagnostics.activeReservations.contains(new ActionId("act-pend-takeover")));

        h.runtime.runtimeTaskKernel().triggerPlayerTakeover("manual override");
        Assertions.assertTrue(
            h.diagnostics.activeReservations.isEmpty(),
            "Player takeover must release PENDING atomic diagnostics reservation");
        h.runtime.runtimeTaskKernel().clearPlayerTakeover();
        h.runtime.taskKernel().reconcileAndClearRestriction(t1.resourceKey(), "cleared");

        // 4. Dimension change interruption
        TaskId taskDim = new TaskId("t-pend-dim");
        h.runtime.taskKernel().submitTask(oneShotTask(taskDim, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-pend-dim", taskDim, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.CONTAINER_CLICK, t1, AccessCapability.EXTRACT, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertTrue(h.diagnostics.activeReservations.contains(new ActionId("act-pend-dim")));

        h.switchDimension(new DimensionId(-1));
        Assertions.assertTrue(
            h.diagnostics.activeReservations.isEmpty(),
            "Dimension change must release PENDING atomic diagnostics reservation");
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
    }

    @Test
    void controlLeaseRenewalChecksActualRequiredCapabilityAndCleansUpKernelStateSynchronously() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        BlockPos3 pos = new BlockPos3(12, 64, 12);
        ResourceKey res = new ResourceKey("block", RuntimeTestHarness.OVERWORLD, "12,64,12");
        TargetRef target = h.registerTarget(pos, 1L, res);

        TaskId interactTask = new TaskId("t-continuous-interact");
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("maxDurationTicks", "20");
        h.runtime.taskKernel().submitTask(oneShotTask(interactTask, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-interact-lease", interactTask, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.CONTINUOUS_INTERACT, target, AccessCapability.INTERACT, null,
                EvidenceRequirement.NONE, null, params, 0L))));

        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.motor.startedLeases.size());
        ControlLease lease = h.motor.startedLeases.get(0);
        Assertions.assertEquals(1, h.runtime.resourceLockManager().activeLockCount());
        Assertions.assertTrue(h.diagnostics.activeReservations.contains(new ActionId("act-interact-lease")));

        // While INTERACT is allowed, renewal succeeds.
        h.clock.advanceMs(200L);
        Assertions.assertEquals(
            LeaseRenewalStatus.RENEWED,
            h.runtime.permitIssuer().renewLease(lease, h.clock.monotonicNanos()));

        // Revoke INTERACT while keeping VIEW allowed -> renewal MUST reject because true capability is INTERACT!
        h.perception.putAccess(target, AccessCapability.VIEW, true, "STILL_VIEWABLE");
        h.perception.putAccess(target, AccessCapability.INTERACT, false, "INTERACT_REVOKED");
        int releasesBefore = h.motor.releasedInputReasons.size();

        LeaseRenewalStatus status = h.runtime.permitIssuer().renewLease(lease, h.clock.monotonicNanos());
        Assertions.assertEquals(LeaseRenewalStatus.REVOKED_CONDITION_DEVIATED, status);
        Assertions.assertTrue(h.motor.releasedInputReasons.size() > releasesBefore);

        // Kernel activeLeases, task.activeLeaseId, lock handle, and diagnostics reservation MUST be cleaned immediately!
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        Assertions.assertTrue(h.diagnostics.activeReservations.isEmpty());

        // Next tick sees task.activeLeaseId cleared and finishes cleanly with FAILED (no permanent hang).
        h.runtime.onClientTick();
        TaskSnapshot finalSnap = h.runtime.taskKernel().taskSnapshot(interactTask).get();
        Assertions.assertEquals(TaskState.FAILED, finalSnap.state());
        Assertions.assertEquals("LEASE_CONDITION_DEVIATED", finalSnap.terminalReasonCode().get());

        // Another task can immediately acquire the same resource without RESOURCE_BUSY.
        TaskId followUpTask = new TaskId("t-followup-view");
        h.runtime.taskKernel().submitTask(oneShotTask(followUpTask, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-followup", followUpTask, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.motor.executedPermits.size());
    }

    @Test
    void synchronousConfirmedProbeWithoutCallbackSettlesAndReleasesLockAndReservationImmediately() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        BlockPos3 pos = new BlockPos3(25, 64, 25);
        ResourceKey res = new ResourceKey("machine", RuntimeTestHarness.OVERWORLD, "25,64,25");
        TargetRef target = h.registerTarget(pos, 1L, res);
        EvidenceRequirement reqEvidence = new EvidenceRequirement(
            Collections.singleton("allowedToWork"),
            2000L,
            null,
            true);

        // Case A: dispatchProbe updates telemetry and returns CONFIRMED synchronously without invoking listener.
        h.probePort.dispatchState = ActionOutcomeState.CONFIRMED;
        h.probePort.onDispatchHook = () -> h.perception.putTelemetry(h.freshTelemetry(
            target,
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.notApplicable("idle"),
            null));

        TaskId tSyncFresh = new TaskId("t-sync-probe-fresh");
        h.runtime.taskKernel().submitTask(oneShotTask(tSyncFresh, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-sync-fresh", tSyncFresh, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                reqEvidence, null, null, 0L))));
        h.runtime.onClientTick();

        Assertions.assertEquals(1, h.probePort.dispatchedProbes.size());
        Assertions.assertEquals(1, h.motor.executedPermits.size(), "Sync CONFIRMED probe must wake and execute immediately");
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        Assertions.assertTrue(h.diagnostics.activeReservations.isEmpty());

        // Case B: dispatchProbe returns CONFIRMED synchronously without callback AND without publishing telemetry.
        h.clock.advanceMs(5000L); // Make previous telemetry stale
        h.perception.telemetryByPos.clear();
        TaskId tSyncMissing = new TaskId("t-sync-probe-missing");
        h.runtime.taskKernel().submitTask(oneShotTask(tSyncMissing, view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-sync-missing", tSyncMissing, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                reqEvidence, null, null, 0L))));
        h.runtime.onClientTick();

        TaskSnapshot missingSnap = h.runtime.taskKernel().taskSnapshot(tSyncMissing).get();
        Assertions.assertEquals(
            TaskState.FAILED,
            missingSnap.state(),
            "Sync CONFIRMED probe with missing telemetry must settle immediately instead of hanging until timeout");
        Assertions.assertEquals(1, h.motor.executedPermits.size());
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        Assertions.assertTrue(h.diagnostics.activeReservations.isEmpty());
    }

    @Test
    void sessionManagerDeduplicatesDiagnosticsSinkRegisteredAsSessionLifecycleListener() {
        RuntimeTestHarness.FakeClock clock = new RuntimeTestHarness.FakeClock();
        RuntimeIdGenerator idGenerator = new RuntimeIdGenerator();
        RuntimeTestHarness.StubActiveProbePort probePort = new RuntimeTestHarness.StubActiveProbePort();
        DualDiagnosticsAndSessionSink combinedSink = new DualDiagnosticsAndSessionSink();
        SessionManager sessionManager = new SessionManager(clock, idGenerator, combinedSink, probePort);

        // Register the exact same DiagnosticsSink instance as a SessionLifecycleListener (mirrors app-bootstrap wiring).
        sessionManager.addListener(combinedSink);

        // Also register an independent listener to confirm normal listeners still fire.
        List<String> externalCallbacks = new ArrayList<String>();
        sessionManager.addListener(new SessionLifecycleListener() {

            @Override
            public void onSessionStarted(SessionId sessionId, DimensionId dimensionId, long epochMillis) {
                externalCallbacks.add("START:" + sessionId.value());
            }

            @Override
            public void onSessionInvalidated(SessionId previousSessionId, String reason, long epochMillis) {
                externalCallbacks.add("STOP:" + previousSessionId.value());
            }
        });

        SessionId s1 = sessionManager.onWorldJoined(RuntimeTestHarness.DEFAULT_WORLD, RuntimeTestHarness.OVERWORLD);
        Assertions.assertEquals(1, combinedSink.openWorldCalls.size(), "World session must open strictly ONCE");
        Assertions.assertEquals(s1, combinedSink.openWorldCalls.get(0));
        Assertions.assertEquals(0, combinedSink.closeWorldCalls.size());
        Assertions.assertEquals(Collections.singletonList("START:" + s1.value()), externalCallbacks);

        SessionId s2 = sessionManager.onDimensionChanged(new DimensionId(-1));
        Assertions.assertEquals(2, combinedSink.openWorldCalls.size(), "Dimension change must open new session ONCE");
        Assertions.assertEquals(1, combinedSink.closeWorldCalls.size(), "Dimension change must close old session ONCE");
        Assertions.assertEquals(s1, combinedSink.closeWorldCalls.get(0));
        Assertions.assertEquals(s2, combinedSink.openWorldCalls.get(1));

        sessionManager.endSession("DISCONNECT");
        Assertions.assertEquals(2, combinedSink.closeWorldCalls.size(), "endSession must close active session ONCE");
        Assertions.assertEquals(s2, combinedSink.closeWorldCalls.get(1));
        Assertions.assertEquals(4, externalCallbacks.size());
    }

    private static RuntimeTestHarness.ScriptedTask oneShotTask(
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

    /**
     * Mimics {@code BlackBoxDiagnosticsSink} implementing both {@link DiagnosticsSink} and
     * {@link SessionLifecycleListener}.
     */
    private static final class DualDiagnosticsAndSessionSink implements DiagnosticsSink, SessionLifecycleListener {

        final List<SessionId> openWorldCalls = new ArrayList<SessionId>();
        final List<SessionId> closeWorldCalls = new ArrayList<SessionId>();

        @Override
        public void onSessionStarted(SessionId sessionId, DimensionId dimensionId, long epochMillis) {
            openWorldSession(sessionId, dimensionId, epochMillis);
        }

        @Override
        public void onSessionInvalidated(SessionId previousSessionId, String reason, long epochMillis) {
            closeWorldSession(previousSessionId, reason, epochMillis);
        }

        @Override
        public void openWorldSession(SessionId sessionId, DimensionId dimensionId, long epochMillis) {
            openWorldCalls.add(sessionId);
        }

        @Override
        public void closeWorldSession(SessionId sessionId, String reason, long epochMillis) {
            closeWorldCalls.add(sessionId);
        }

        @Override
        public void openTaskArchive(TaskId taskId, SessionId sessionId, String pluginId, String title, long epochMillis) {
            // No-op.
        }

        @Override
        public void closeTaskArchive(
            TaskId taskId,
            TaskState terminalState,
            String rootCauseCode,
            String summaryText,
            long epochMillis) {
            // No-op.
        }

        @Override
        public void record(DiagnosticsEvent event) {
            // No-op.
        }

        @Override
        public void submitSnapshot(FieldSnapshotRequest snapshot) {
            // No-op.
        }

        @Override
        public DiagnosticsHealthSnapshot health() {
            return new DiagnosticsHealthSnapshot(DiagnosticsHealthState.HEALTHY, 0, 100, 0L, "");
        }

        @Override
        public boolean reserveBudget(ActionId actionId, int estimatedEvents) {
            return true;
        }

        @Override
        public void releaseUnusedReservation(ActionId actionId) {
            // No-op.
        }

        @Override
        public Optional<String> activeLogDirectoryPath() {
            return Optional.empty();
        }

        @Override
        public Optional<String> taskArchiveDirectoryPath(TaskId taskId) {
            return Optional.empty();
        }
    }
}
