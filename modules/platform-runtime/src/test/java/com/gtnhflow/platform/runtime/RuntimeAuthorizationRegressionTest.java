package com.gtnhflow.platform.runtime;

import static com.gtnhflow.platform.runtime.RuntimeTestHarness.DEFAULT_PLUGIN_ID;
import static com.gtnhflow.platform.runtime.RuntimeTestHarness.OVERWORLD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.permit.LeaseRenewalStatus;
import com.gtnhflow.api.internal.probe.ProbeCompletionEvent;
import com.gtnhflow.api.internal.probe.ProbeCompletionState;
import com.gtnhflow.api.internal.probe.ProbeQuotaDecision;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;

/** Exercise live submissions, including callbacks that arrive before the next client tick. */
final class RuntimeAuthorizationRegressionTest {

    private final RuntimeTestHarness h = new RuntimeTestHarness();
    private final TargetRef target = targetAt(1);
    private final TaskId owner = new TaskId("owner");

    private TargetRef targetAt(int x) {
        return h.registerTarget(new BlockPos3(x, 64, 2), 1L, new ResourceKey("block", OVERWORLD, x + ",64,2"));
    }

    private ActionRequest open(TaskId task, String plugin, String action, TargetRef ref) {
        return RuntimeTestHarness.atomicRequest(action, task, TaskGeneration.INITIAL, "open", plugin,
            ActionKind.OPEN_CONTAINER, ref, AccessCapability.OPEN, null, null, null, null, 0L);
    }

    private void submit(TaskId task, ActionRequest request) {
        h.runtime.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(
            task, DEFAULT_PLUGIN_ID, null, Collections.emptyList(),
            view -> view.lastOutcome().isPresent() ? Optional.empty() : Optional.of(request)));
        h.runtime.onClientTick();
    }

    private void rejected(TaskId task, GateId gate, String code) {
        GateDecision decision = h.runtime.runtimeTaskKernel().lastGateDecision(task).get();
        assertEquals(gate, decision.decidedAtGate());
        assertEquals(code, decision.reason().get().reasonCode());
        assertEquals(1L, h.diagnostics.events.stream().filter(e ->
            e.category() == DiagCategory.GATE_REJECT && code.equals(e.reasonCode())).count());
    }

    private void idle() {
        assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        assertTrue(h.diagnostics.activeReservations.isEmpty());
        assertTrue(h.motor.executedPermits.isEmpty());
    }

    @Test
    void configurationIsBoundToRegistrationAndCannotGrantSpatialAccess() {
        String id = "local";
        ConfigService old = h.registerSimplePlugin(id).capturedContext.configService();
        ConfigSnapshot profile = new ConfigSnapshot(1, ConfigScope.PLUGIN_PROFILE, RuntimeTestHarness.DEFAULT_WORLD,
            id, Collections.singletonMap("enabled", "true"));
        old.write(profile);
        ConfigSnapshot policy = new ConfigSnapshot(1, ConfigScope.WORLD_PROFILE, RuntimeTestHarness.DEFAULT_WORLD,
            "platform.spatial_access", Collections.singletonMap("allow", "true"));
        assertThrows(SecurityException.class, () -> old.write(policy));
        assertThrows(SecurityException.class, () -> old.read(ConfigScope.GLOBAL, null, id));
        assertThrows(SecurityException.class, () -> old.read(ConfigScope.PLUGIN_PROFILE,
            RuntimeTestHarness.DEFAULT_WORLD, DEFAULT_PLUGIN_ID));
        h.runtime.pluginLifecycleHost().unregisterPlugin(id);
        ConfigService fresh = h.registerSimplePlugin(id).capturedContext.configService();
        assertThrows(SecurityException.class, () -> old.write(profile));
        assertThrows(SecurityException.class, () -> old.write(policy));
        assertEquals(profile.entries(), fresh.read(ConfigScope.PLUGIN_PROFILE,
            RuntimeTestHarness.DEFAULT_WORLD, id).entries());
        assertTrue(h.runtime.configService().read(policy.scope(), RuntimeTestHarness.DEFAULT_WORLD,
            policy.namespace()).entries().isEmpty());
        assertEquals(5, h.diagnostics.gateRejectEvents().size());
        h.perception.putAccess(target, AccessCapability.OPEN, false, "DENIED");
        submit(owner, open(owner, DEFAULT_PLUGIN_ID, "denied", target));
        rejected(owner, GateId.G02, "ACCESS_DENIED");
        idle();
    }

    private void click(TaskId task, TargetRef ref, String direction) {
        submit(task, RuntimeTestHarness.atomicRequest(task.value(), task, TaskGeneration.INITIAL, "click",
            DEFAULT_PLUGIN_ID, ActionKind.CONTAINER_CLICK, ref, AccessCapability.EXTRACT, null, null, null,
            Collections.singletonMap("operationDirection", direction), 0L));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void cursorIsSharedEvenIfMotorOnlyReportsTheTarget(boolean stop) {
        h.motor.immediateAtomicState = stop ? ActionOutcomeState.PENDING : ActionOutcomeState.UNKNOWN;
        click(owner, target, "PICKUP_TO_CURSOR");
        if (stop) {
            assertEquals(2, h.runtime.resourceLockManager().activeLockCount());
            h.motor.onReleaseHook = () -> h.motor.listener.onAtomicExecutionReport(new MotorExecutionReport(
                new ActionId(owner.value()), ActionOutcomeState.CONFIRMED, "OK", "", 1L, null, null, null,
                Collections.singleton(target.resourceKey()), false, h.clock.monotonicNanos()));
            h.runtime.taskKernel().triggerEmergencyStop("stop");
            assertTrue(h.runtime.taskKernel().resetEmergencyStop("verified"));
        }
        assertEquals(2, h.runtime.taskKernel().unresolvedRestrictions().size());
        assertTrue(h.runtime.taskKernel().reconcileAndClearRestriction(target.resourceKey(), "target checked"));
        TaskId blocked = new TaskId("blocked");
        click(blocked, targetAt(2), "place_from_cursor");
        rejected(blocked, GateId.G03, "UNRESOLVED_EFFECT");
        assertEquals(1, h.motor.executedPermits.size());
        assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        assertTrue(h.diagnostics.activeReservations.isEmpty());
        h.motor.immediateAtomicState = ActionOutcomeState.CONFIRMED;
        click(new TaskId("shift"), targetAt(3), "SHIFT_TRANSFER");
        assertEquals(2, h.motor.executedPermits.size());
        assertTrue(h.runtime.taskKernel().reconcileAndClearRestriction(ResourceLockManager.PLAYER_CURSOR, "checked"));
        click(new TaskId("next"), targetAt(4), "PICKUP_TO_CURSOR");
        assertEquals(3, h.motor.executedPermits.size());
    }

    @Test
    void taskCannotBorrowAnotherActiveTasksIdentityOrRegisteredPlugin() {
        TaskId other = new TaskId("other");
        h.motor.immediateAtomicState = ActionOutcomeState.PENDING;
        submit(other, open(other, DEFAULT_PLUGIN_ID, "original", targetAt(2)));
        submit(owner, open(other, DEFAULT_PLUGIN_ID, "borrow", target));
        rejected(owner, GateId.G01, "TASK_IDENTITY_MISMATCH");
        assertEquals(owner, h.diagnostics.gateRejectEvents().get(0).taskId().get());
        h.diagnostics.clearEvents();
        h.registerSimplePlugin("second-plugin");
        TaskId second = new TaskId("second");
        submit(second, open(second, "second-plugin", "borrow-plugin", target));
        rejected(second, GateId.G01, "TASK_IDENTITY_MISMATCH");
        assertEquals(1, h.motor.executedPermits.size());
        assertEquals(1, h.runtime.resourceLockManager().activeLockCount());
    }

    @Test
    void refusesPluginSuppliedProbeAndReadOnlyOpen() {
        submit(owner, RuntimeTestHarness.atomicRequest("probe", owner, TaskGeneration.INITIAL, "s", DEFAULT_PLUGIN_ID,
            ActionKind.ACTIVE_PROBE, target, AccessCapability.VIEW, null, null, null, null, 0L));
        rejected(owner, GateId.G01, "TASK_REVOKED");
        TaskId view = new TaskId("view");
        h.perception.putAccess(target, AccessCapability.OPEN, false, "VIEW_ONLY");
        submit(view, RuntimeTestHarness.atomicRequest("read", view, TaskGeneration.INITIAL, "s", DEFAULT_PLUGIN_ID,
            ActionKind.OPEN_CONTAINER, target, AccessCapability.VIEW, null, null, null, null, 0L));
        rejected(view, GateId.G02, "CAPABILITY_MISMATCH");
        assertTrue(h.probePort.dispatchedProbes.isEmpty());
        idle();
    }

    @Test
    void noWhitelistOrThrowingWhitelistCannotAdmitOrLeakBudget() {
        h.runtime.actionSupportPolicy().unregisterPluginWhitelist(DEFAULT_PLUGIN_ID);
        submit(owner, open(owner, DEFAULT_PLUGIN_ID, "missing", target));
        rejected(owner, GateId.G02, "WHITELIST_MISSING");
        h.runtime.actionSupportPolicy().registerPluginWhitelist(DEFAULT_PLUGIN_ID, r -> {
            throw new IllegalStateException("invalid rule");
        });
        TaskId other = new TaskId("other");
        submit(other, open(other, DEFAULT_PLUGIN_ID, "exception", target));
        rejected(other, GateId.G02, "GATE_INTERNAL_ERROR");
        idle();
    }

    @Test
    void duplicateIdCannotOverwriteAnotherPendingAttemptOrItsReservation() {
        h.motor.immediateAtomicState = ActionOutcomeState.PENDING;
        submit(owner, open(owner, DEFAULT_PLUGIN_ID, "unique", target));
        TaskId other = new TaskId("other");
        submit(other, open(other, DEFAULT_PLUGIN_ID, "unique", targetAt(2)));
        rejected(other, GateId.G01, "ACTION_ID_REUSED");
        assertFalse(h.diagnostics.gateRejectEvents().get(0).actionId().isPresent());
        assertEquals(Collections.singleton(new ActionId("unique")), h.diagnostics.activeReservations);
        assertEquals(1, h.motor.executedPermits.size());
        h.runtime.taskKernel().cancelTask(owner, "cancel");
        assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        assertTrue(h.diagnostics.activeReservations.isEmpty());
    }

    @Test
    void renewalCannotExtendBeyondStepDeadlineOrChooseAnUnboundedPeriod() {
        long deadline = h.clock.monotonicNanos() + 1_100_000_000L;
        submit(owner, RuntimeTestHarness.atomicRequest("move", owner, TaskGeneration.INITIAL, "s", DEFAULT_PLUGIN_ID,
            ActionKind.MOVE_TO_TARGET, target, AccessCapability.VIEW, null, null, null,
            Collections.singletonMap("maxDurationTicks", "2147483647"), deadline));
        ControlLease lease = h.motor.startedLeases.get(0);
        assertEquals(h.runtime.runtimeConfig().defaultLeaseDurationTicks(), lease.maxDurationTicks());
        h.clock.advanceMs(900L);
        assertEquals(LeaseRenewalStatus.RENEWED, h.runtime.permitIssuer().renewLease(lease, h.clock.monotonicNanos()));
        h.clock.advanceMs(201L);
        h.runtime.onClientTick();
        assertEquals(0, h.runtime.runtimePermitIssuer().activeLeaseCount());
        assertTrue(h.motor.releasedInputReasons.contains("LEASE_EXPIRED"));
        idle();
    }

    @Test
    void renewalAtPeriodBoundaryCannotRepeatAtTheHardRequestDeadline() {
        long period = h.runtime.runtimeConfig().defaultLeaseDurationTicks() * RuntimeConfig.NANOS_PER_TICK;
        long deadline = h.clock.monotonicNanos() + period + RuntimeConfig.NANOS_PER_TICK;
        submit(owner, RuntimeTestHarness.atomicRequest("move", owner, TaskGeneration.INITIAL, "s", DEFAULT_PLUGIN_ID,
            ActionKind.MOVE_TO_TARGET, target, AccessCapability.VIEW, null, null, null, null, deadline));
        ControlLease lease = h.motor.startedLeases.get(0);
        h.clock.advanceNanos(period);
        assertEquals(LeaseRenewalStatus.RENEWED, h.runtime.permitIssuer().renewLease(lease, h.clock.monotonicNanos()));
        h.clock.advanceNanos(RuntimeConfig.NANOS_PER_TICK);
        assertEquals(LeaseRenewalStatus.REVOKED_CONDITION_DEVIATED, h.runtime.permitIssuer().renewLease(lease, deadline));
        assertTrue(h.motor.releasedInputReasons.contains("LEASE_EXPIRED"));
        assertEquals(0, h.runtime.runtimePermitIssuer().activeLeaseCount());
        idle();
    }

    @Test
    void wrongTargetCompletionCannotStrandWaitingTask() {
        startRefresh(false);
        TargetRef other = targetAt(2);
        completeProbe(other);
        assertEquals(TaskState.FAILED, h.runtime.taskKernel().taskSnapshot(owner).get().state());
        idle();
    }

    @Test
    void lateActiveEvidenceCannotWinAgainstTimeout() {
        startRefresh(false);
        h.clock.advanceMs(3001L);
        completeProbe(target);
        assertEquals("PROBE_TIMEOUT", h.runtime.taskKernel().taskSnapshot(owner).get().terminalReasonCode().get());
        idle();
    }

    @Test
    void latePassiveEvidenceCannotWakeExpiredWait() {
        startRefresh(true);
        h.clock.advanceMs(3001L);
        h.perception.putTelemetry(h.freshTelemetry(target, EvidenceValue.known(true),
            EvidenceValue.known(true), EvidenceValue.known(1), null));
        h.runtime.onClientTick();
        assertEquals("PROBE_TIMEOUT", h.runtime.taskKernel().taskSnapshot(owner).get().terminalReasonCode().get());
        idle();
    }

    @Test
    void expiredRequestStillConsumesItsActionNumber() {
        submit(owner, RuntimeTestHarness.atomicRequest("expired", owner, TaskGeneration.INITIAL, "s", DEFAULT_PLUGIN_ID,
            ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null, null, null, null,
            h.clock.monotonicNanos() - 1L));
        rejected(owner, GateId.G01, "DEADLINE_EXCEEDED");
        TaskId other = new TaskId("second");
        submit(other, open(other, DEFAULT_PLUGIN_ID, "expired", target));
        rejected(other, GateId.G01, "ACTION_ID_REUSED");
        idle();
    }

    @Test
    void originalAndDerivedIdsCannotCollideEvenAcrossDifferentRetryHistories() {
        TaskId first = new TaskId("first");
        TaskId second = new TaskId("second");
        submit(first, open(first, DEFAULT_PLUGIN_ID, "probe-2", targetAt(2)));
        submit(second, open(second, DEFAULT_PLUGIN_ID, "act-4", targetAt(3)));
        startRefresh(false, "probe-1", 0L);
        ActionId probe = h.probePort.dispatchedProbes.get(0).actionId();
        assertNotEquals("probe-1", probe.value());
        assertNotEquals("probe-2", probe.value());
        assertEquals("probe-1", probe.previousActionId().get().value());
        completeProbe(target);
        ActionId retry = h.motor.executedPermits.get(2).actionId();
        assertNotEquals("act-4", retry.value());
        assertEquals("probe-1", retry.previousActionId().get().value());
        TaskId third = new TaskId("third");
        submit(third, new ActionRequest(new ActionId(retry.value(), new ActionId("unrelated")), third,
            TaskGeneration.INITIAL, new StepId("s"), DEFAULT_PLUGIN_ID, ActionKind.OPEN_CONTAINER,
            ActionKind.OPEN_CONTAINER.requiredExecutionMode(), target, AccessCapability.OPEN, null, null, null, null, 0L));
        rejected(third, GateId.G01, "ACTION_ID_REUSED");
        assertEquals(3, h.motor.executedPermits.size());
        assertTrue(h.diagnostics.activeReservations.isEmpty());
    }

    @Test
    void passiveRetrySkipsAnIdMatchingItsParent() {
        startRefresh(true, "act-1", 0L);
        h.perception.putTelemetry(h.freshTelemetry(target, EvidenceValue.known(true),
            EvidenceValue.known(true), EvidenceValue.known(1), null));
        h.runtime.onClientTick();
        ActionId retry = h.motor.executedPermits.get(0).actionId();
        assertNotEquals("act-1", retry.value());
        assertEquals("act-1", retry.previousActionId().get().value());
        assertTrue(h.probePort.dispatchedProbes.isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"CLOSE_CONTAINER,VIEW", "CONTAINER_CLICK,OPEN", "ATOMIC_TRANSFER,VIEW", "MOVE_TO_TARGET,OPEN",
        "LOOK_AT_TARGET,INTERACT", "CONTINUOUS_INTERACT,VIEW", "RIGHT_CLICK_BLOCK,VIEW"})
    void cannotChangeCapabilityForAnAction(ActionKind kind, AccessCapability capability) {
        submit(owner, RuntimeTestHarness.atomicRequest("mismatch", owner, TaskGeneration.INITIAL, "s", DEFAULT_PLUGIN_ID,
            kind, target, capability, null, null, null, null, 0L));
        rejected(owner, GateId.G02, "CAPABILITY_MISMATCH");
        assertTrue(h.motor.startedLeases.isEmpty());
        idle();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void nullOrBlankWhitelistResultFailsClosedAndReleasesBudget(boolean nullResult) {
        h.runtime.actionSupportPolicy().registerPluginWhitelist(DEFAULT_PLUGIN_ID,
            r -> nullResult ? null : Optional.of("  "));
        submit(owner, open(owner, DEFAULT_PLUGIN_ID, "invalid", target));
        rejected(owner, GateId.G02, "GATE_INTERNAL_ERROR");
        assertEquals(Collections.singletonList(new ActionId("invalid")), h.diagnostics.releasedReservations);
        idle();
    }

    @Test
    void throwingRuleProviderAtG05DoesNotInterruptTheNextTaskOrKeepItsLock() {
        h.runtime.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(owner, DEFAULT_PLUGIN_ID, null, null,
            view -> Optional.of(open(owner, DEFAULT_PLUGIN_ID, "broken", target))) {
            @Override
            public List<GateCheck> gateChecks() {
                throw new IllegalStateException("invalid rule provider");
            }
        });
        TaskId other = new TaskId("other");
        submit(other, open(other, DEFAULT_PLUGIN_ID, "ok", target));
        rejected(owner, GateId.G05, "GATE_INTERNAL_ERROR");
        assertEquals(1, h.diagnostics.eventsOfCategory(DiagCategory.UNCAUGHT_ERROR).size());
        assertEquals(1, h.motor.executedPermits.size());
        assertEquals(other, h.motor.executedPermits.get(0).taskId());
        assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        assertTrue(h.diagnostics.activeReservations.isEmpty());
    }

    @Test
    void gateChecksAreReadOnlyAtG05AfterRefreshAndExceptionsCannotEscapeTheCallback() {
        ActionRequest request = RuntimeTestHarness.atomicRequest("refresh", owner, TaskGeneration.INITIAL, "s",
            DEFAULT_PLUGIN_ID, ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
            new EvidenceRequirement(Collections.singleton("active"), 1000L, null, true), null, null, 0L);
        h.runtime.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(owner, DEFAULT_PLUGIN_ID, null, null,
            view -> Optional.of(request)) {
            @Override
            public List<GateCheck> gateChecks() {
                throw new IllegalStateException("rule lookup during retry");
            }
        });
        h.runtime.onClientTick();
        assertEquals(TaskState.WAITING, h.runtime.taskKernel().taskSnapshot(owner).get().state());
        assertTrue(h.diagnostics.gateRejectEvents().isEmpty());
        completeProbe(target);
        rejected(owner, GateId.G05, "GATE_INTERNAL_ERROR");
        assertEquals(1, h.probePort.dispatchedProbes.size());
        idle();
    }

    @Test
    void lateUnknownAfterCancellationCannotReopenReconciledResourcesOrReleaseAgain() {
        h.motor.immediateAtomicState = ActionOutcomeState.PENDING;
        submit(owner, open(owner, DEFAULT_PLUGIN_ID, "old", target));
        h.runtime.taskKernel().cancelTask(owner, "cancel");
        assertTrue(h.runtime.taskKernel().reconcileAndClearRestriction(target.resourceKey(), "checked"));
        TaskId other = new TaskId("other");
        submit(other, open(other, DEFAULT_PLUGIN_ID, "new", target));
        h.motor.listener.onAtomicExecutionReport(new MotorExecutionReport(new ActionId("old"), ActionOutcomeState.UNKNOWN,
            "LATE", "", 0L, null, null, null, Collections.singleton(target.resourceKey()), false, h.clock.monotonicNanos()));
        assertEquals(TaskState.CANCELLED, h.runtime.taskKernel().taskSnapshot(owner).get().state());
        assertTrue(h.runtime.taskKernel().unresolvedRestrictions().isEmpty());
        assertEquals(1, h.runtime.resourceLockManager().activeLockCount());
        assertEquals(Collections.singleton(new ActionId("new")), h.diagnostics.activeReservations);
        assertEquals(Collections.singletonList(new ActionId("old")), h.diagnostics.releasedReservations);
        assertTrue(h.diagnostics.events.stream().anyMatch(e ->
            "LATE_OR_UNKNOWN_ATOMIC_RECEIPT".equals(e.reasonCode()) && !e.taskId().isPresent()));
    }

    private TargetRef differentEndpoint() {
        return new TargetRef(h.activeSession, OVERWORLD, target.position(), "other", target.instanceVersion(),
            target.resourceKey());
    }

    @Test
    void g04RejectsAChangedEndpointWithSameVersion() {
        h.perception.putTarget(differentEndpoint());
        submit(owner, open(owner, DEFAULT_PLUGIN_ID, "open", target));
        rejected(owner, GateId.G04, "TARGET_CHANGED");
        idle();
    }

    @Test
    void g04RejectsTrustedInventoryFromAnotherEndpoint() {
        h.perception.putInventory(new ContainerInventorySnapshot(differentEndpoint(), new SnapshotStamp(
            h.activeSession, OVERWORLD, TelemetrySource.CONTAINER_SYNC, h.clock.monotonicNanos(), h.clock.clientTick(), 1L),
            true, Collections.emptyList(), Collections.emptyList()));
        submit(owner, RuntimeTestHarness.atomicRequest("read", owner, TaskGeneration.INITIAL, "s", DEFAULT_PLUGIN_ID,
            ActionKind.CONTAINER_CLICK, target, AccessCapability.INSERT, null,
            new EvidenceRequirement(Collections.emptySet(), 1000L, TelemetrySource.CONTAINER_SYNC, false), null, null, 0L));
        rejected(owner, GateId.G04, "TARGET_CHANGED");
        idle();
    }

    @Test
    void g07RejectsAChangedResourceWithSameVersion() {
        h.motor.onPrecheckHook = () -> h.perception.putTarget(new TargetRef(h.activeSession, OVERWORLD,
            target.position(), null, target.instanceVersion(), new ResourceKey("block", OVERWORLD, "other")));
        submit(owner, open(owner, DEFAULT_PLUGIN_ID, "open", target));
        rejected(owner, GateId.G07, "REQUEST_CHANGED");
        idle();
    }

    @Test
    void leaseRenewalRejectsAChangedEndpointWithSameVersion() {
        submit(owner, RuntimeTestHarness.atomicRequest("look", owner, TaskGeneration.INITIAL, "s", DEFAULT_PLUGIN_ID,
            ActionKind.LOOK_AT_TARGET, target, AccessCapability.VIEW, null, null, null, null, 0L));
        ControlLease lease = h.motor.startedLeases.get(0);
        h.perception.putTarget(differentEndpoint());
        assertEquals(LeaseRenewalStatus.REVOKED_CONDITION_DEVIATED,
            h.runtime.permitIssuer().renewLease(lease, h.clock.monotonicNanos()));
        assertTrue(h.motor.releasedInputReasons.contains("LEASE_CONDITION_DEVIATED"));
        idle();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void mismatchedTelemetryCannotWakeTheCorrectTarget(boolean passive) {
        startRefresh(passive);
        TargetTelemetrySnapshot evidence = h.freshTelemetry(differentEndpoint(), EvidenceValue.known(true),
            EvidenceValue.known(true), EvidenceValue.known(1), null);
        h.perception.putTelemetry(evidence);
        if (passive) {
            h.runtime.onClientTick();
        } else {
            h.probePort.listener.onProbeCompleted(new ProbeCompletionEvent(
                h.probePort.dispatchedProbes.get(0).actionId(), h.activeSession, target,
                ProbeCompletionState.COMPLETED_FRESH, "OK", "", evidence, h.clock.monotonicNanos()));
        }
        assertEquals("TARGET_CHANGED", h.runtime.taskKernel().taskSnapshot(owner).get().terminalReasonCode().get());
        idle();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void expiryWinsAtExactProbeTimeout(boolean passive) {
        startRefresh(passive);
        h.clock.advanceNanos(h.runtime.runtimeConfig().probeTimeoutNanos());
        if (passive) {
            h.perception.putTelemetry(h.freshTelemetry(target, EvidenceValue.known(true),
                EvidenceValue.known(true), EvidenceValue.known(1), null));
            h.runtime.onClientTick();
        } else {
            completeProbe(target);
        }
        assertEquals("PROBE_TIMEOUT", h.runtime.taskKernel().taskSnapshot(owner).get().terminalReasonCode().get());
        idle();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void originalDeadlineTakesPriorityOverRefreshTimeout(boolean passive) {
        startRefresh(passive, "open", h.clock.monotonicNanos() + 1_000_000L);
        h.clock.advanceMs(2L);
        if (passive) {
            h.perception.putTelemetry(h.freshTelemetry(target, EvidenceValue.known(true),
                EvidenceValue.known(true), EvidenceValue.known(1), null));
            h.runtime.onClientTick();
        } else {
            completeProbe(target);
        }
        assertEquals("DEADLINE_EXCEEDED", h.runtime.taskKernel().taskSnapshot(owner).get().terminalReasonCode().get());
        idle();
    }

    private void startRefresh(boolean passive) {
        startRefresh(passive, "open", 0L);
    }

    private void startRefresh(boolean passive, String action, long deadline) {
        if (passive) {
            h.probePort.quotaDecision = new ProbeQuotaDecision(
                true, true, true, "OK", "", null);
        }
        submit(owner, RuntimeTestHarness.atomicRequest(action, owner, TaskGeneration.INITIAL, "s", DEFAULT_PLUGIN_ID,
            ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
            new EvidenceRequirement(Collections.singleton("active"), 1000L, null, true), null, null, deadline));
        assertEquals(TaskState.WAITING, h.runtime.taskKernel().taskSnapshot(owner).get().state());
    }

    private void completeProbe(TargetRef ref) {
        TargetTelemetrySnapshot telemetry =
            h.freshTelemetry(ref, EvidenceValue.known(true), EvidenceValue.known(true), EvidenceValue.known(1), null);
        h.perception.putTelemetry(telemetry);
        h.probePort.listener.onProbeCompleted(new ProbeCompletionEvent(
            h.probePort.dispatchedProbes.get(0).actionId(), h.activeSession, ref,
            ProbeCompletionState.COMPLETED_FRESH, "OK", "", telemetry, h.clock.monotonicNanos()));
    }
}
