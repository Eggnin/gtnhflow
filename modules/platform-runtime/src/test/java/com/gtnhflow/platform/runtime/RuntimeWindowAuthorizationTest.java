package com.gtnhflow.platform.runtime;

import static com.gtnhflow.platform.runtime.RuntimeTestHarness.DEFAULT_PLUGIN_ID;
import static com.gtnhflow.platform.runtime.RuntimeTestHarness.OVERWORLD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.task.TaskState;

final class RuntimeWindowAuthorizationTest {

    private final RuntimeTestHarness h = new RuntimeTestHarness();
    private final TaskId task = new TaskId("window-owner");
    private final TargetRef target = h.registerTarget(new BlockPos3(3, 64, 1), 1L, new ResourceKey("window", OVERWORLD, "A"));
    private final ContainerSessionId window = new ContainerSessionId(task, target, 4, 1L);
    private final List<ActionOutcome> receipts = new ArrayList<>();

    private ActionRequest request(ActionKind kind, ContainerSessionId binding) {
        AccessCapability capability = kind == ActionKind.CONTAINER_CLICK ? AccessCapability.EXTRACT : AccessCapability.OPEN;
        return RuntimeTestHarness.atomicRequest(kind.name(), task, TaskGeneration.INITIAL, "step", DEFAULT_PLUGIN_ID,
            kind, target, capability, binding, null, null, null, 0L);
    }

    private void start(ActionRequest first) {
        h.motor.immediateAtomicState = ActionOutcomeState.PENDING;
        h.runtime.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(task, DEFAULT_PLUGIN_ID, null, null, view -> {
            if (!view.lastOutcome().isPresent()) {
                return Optional.of(first);
            }
            ActionOutcome outcome = view.lastOutcome().get();
            receipts.add(outcome);
            if (!outcome.containerSessionId().isPresent()) {
                return Optional.empty();
            }
            return Optional.of(request(receipts.size() == 1 ? ActionKind.CONTAINER_CLICK : ActionKind.CLOSE_CONTAINER,
                outcome.containerSessionId().get()));
        }));
        h.runtime.onClientTick();
    }

    private void settle(ActionOutcomeState state, ContainerSessionId reported) {
        h.motor.listener.onAtomicExecutionReport(new MotorExecutionReport(
            h.motor.executedPermits.get(receipts.size()).actionId(), state, state.name(), "",
            state == ActionOutcomeState.CONFIRMED ? 1L : 0L, reported, null, null,
            Collections.singleton(target.resourceKey()), false, h.clock.monotonicNanos()));
    }

    @Test
    void cancellingPendingOpenDetachesBeforeMotorCleanup() {
        start(request(ActionKind.OPEN_CONTAINER, null));
        h.motor.onReleaseHook = () -> settle(ActionOutcomeState.CONFIRMED, window);
        h.runtime.taskKernel().cancelTask(task, "cancel");
        assertEquals(Collections.singletonList("cancel"), h.motor.releasedInputReasons);
        assertEquals(TaskState.CANCELLED, h.runtime.taskKernel().taskSnapshot(task).get().state());
        assertEquals(1, h.runtime.taskKernel().unresolvedRestrictions().size());
        assertIdle();
    }

    @Test
    void pauseReleasesOnlyTheOwningTasksConfirmedWindow() {
        start(request(ActionKind.OPEN_CONTAINER, null));
        h.motor.activeWindow = window;
        settle(ActionOutcomeState.CONFIRMED, window);
        TaskId queued = new TaskId("unrelated");
        h.runtime.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(queued, DEFAULT_PLUGIN_ID,
            null, null, view -> Optional.empty()));
        h.runtime.taskKernel().cancelTask(queued, "skip");
        assertTrue(h.motor.releasedInputReasons.isEmpty());
        h.runtime.taskKernel().pauseTask(task, "pause");
        assertEquals(Collections.singletonList("pause"), h.motor.releasedInputReasons);
        assertTrue(h.runtime.taskKernel().unresolvedRestrictions().isEmpty());
        assertIdle();
    }

    @Test
    void confirmedOpenAndClickCarryVerifiedIdentityThroughFreshGatesAndCloseDropsIt() {
        start(request(ActionKind.OPEN_CONTAINER, null));
        h.motor.activeWindow = window;
        settle(ActionOutcomeState.CONFIRMED, window);
        h.runtime.onClientTick();
        assertEquals(window, receipts.get(0).containerSessionId().get());
        assertEquals(ActionKind.CONTAINER_CLICK, h.motor.executedPermits.get(1).actionKind());
        assertEquals(window, h.motor.executedPermits.get(1).containerSessionId().get());
        settle(ActionOutcomeState.CONFIRMED, window);
        h.runtime.onClientTick();
        assertEquals(window, receipts.get(1).containerSessionId().get());
        assertEquals(ActionKind.CLOSE_CONTAINER, h.motor.executedPermits.get(2).actionKind());
        assertEquals(window, h.motor.executedPermits.get(2).containerSessionId().get());
        settle(ActionOutcomeState.CONFIRMED, window);
        h.runtime.onClientTick();
        assertFalse(receipts.get(2).containerSessionId().isPresent());
        assertEquals(TaskState.SUCCEEDED, h.runtime.taskKernel().taskSnapshot(task).get().state());
        assertEquals(3, h.motor.precheckCalls);
        assertEquals(3, h.motor.executedPermits.size());
        assertIdle();
    }

    @Test
    void openDoesNotInventAMissingReportIdentity() {
        assertNoWindow(null, window, ActionOutcomeState.CONFIRMED);
    }

    @Test
    void openDoesNotPublishAnInactiveWindow() {
        assertNoWindow(window, null, ActionOutcomeState.CONFIRMED);
    }

    @Test
    void openDoesNotPublishAReusedWindowNumber() {
        assertNoWindow(window, new ContainerSessionId(task, target, 4, 2L), ActionOutcomeState.CONFIRMED);
    }

    @Test
    void openDoesNotPublishAnotherTasksWindow() {
        ContainerSessionId foreign = new ContainerSessionId(new TaskId("other"), target, 4, 1L);
        assertNoWindow(foreign, foreign, ActionOutcomeState.CONFIRMED);
    }

    @Test
    void openDoesNotPublishAnotherEndpointsWindow() {
        TargetRef otherEndpoint = new TargetRef(h.activeSession, OVERWORLD, target.position(), "side", 1L, target.resourceKey());
        ContainerSessionId wrongTarget = new ContainerSessionId(task, otherEndpoint, 4, 1L);
        assertNoWindow(wrongTarget, wrongTarget, ActionOutcomeState.CONFIRMED);
    }

    @Test
    void openDoesNotPublishWindowZero() {
        ContainerSessionId zero = new ContainerSessionId(task, target, 0, 1L);
        assertNoWindow(zero, zero, ActionOutcomeState.CONFIRMED);
    }

    @Test
    void rejectedOpenDoesNotPublishAWindow() {
        assertNoWindow(window, window, ActionOutcomeState.REJECTED);
    }

    @Test
    void unknownOpenDoesNotPublishAWindowAfterReconciliation() {
        assertNoWindow(window, window, ActionOutcomeState.UNKNOWN);
    }

    private void assertNoWindow(ContainerSessionId reported, ContainerSessionId active, ActionOutcomeState state) {
        start(request(ActionKind.OPEN_CONTAINER, null));
        h.motor.activeWindow = active;
        settle(state, reported);
        if (state == ActionOutcomeState.UNKNOWN) {
            assertEquals(TaskState.RECONCILING, h.runtime.taskKernel().taskSnapshot(task).get().state());
            assertTrue(h.runtime.taskKernel().reconcileAndClearRestriction(target.resourceKey(), "checked"));
            h.runtime.taskKernel().resumeTask(task);
        }
        h.runtime.onClientTick();
        assertEquals(state, receipts.get(0).state());
        assertFalse(receipts.get(0).containerSessionId().isPresent());
        assertEquals(1, h.motor.executedPermits.size());
        assertIdle();
    }

    @Test
    void g06RejectsForeignActiveWindowEvenWhenItsIdentityIsCopiedExactly() {
        h.motor.activeWindow = new ContainerSessionId(new TaskId("another"), target, 4, 1L);
        start(request(ActionKind.CONTAINER_CLICK, h.motor.activeWindow));
        assertWindowRejected(GateId.G06, 0);
    }

    @Test
    void g06CannotInferWindowIdentityFromAnUnboundClick() {
        h.motor.activeWindow = window;
        start(request(ActionKind.CONTAINER_CLICK, null));
        assertWindowRejected(GateId.G06, 0);
    }

    @Test
    void g07RejectsReusedWindowIdAfterPrecheckEvenWithAConfirmedOpen() {
        start(request(ActionKind.OPEN_CONTAINER, null));
        h.motor.activeWindow = window;
        settle(ActionOutcomeState.CONFIRMED, window);
        h.motor.onPrecheckHook = () -> h.motor.activeWindow = new ContainerSessionId(task, target, 4, 2L);
        h.runtime.onClientTick();
        assertEquals(window, receipts.get(0).containerSessionId().get());
        assertWindowRejected(GateId.G07, 1);
    }

    private void assertWindowRejected(GateId gate, int sent) {
        GateDecision decision = h.runtime.runtimeTaskKernel().lastGateDecision(task).get();
        assertEquals(gate, decision.decidedAtGate());
        assertEquals("WINDOW_CHANGED", decision.reason().get().reasonCode());
        assertEquals(1, h.diagnostics.gateRejectEvents().size());
        assertEquals(sent, h.motor.executedPermits.size());
        assertIdle();
    }

    private void assertIdle() {
        assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        assertTrue(h.diagnostics.activeReservations.isEmpty());
    }
}
