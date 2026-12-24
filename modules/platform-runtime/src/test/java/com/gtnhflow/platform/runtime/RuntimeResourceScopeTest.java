package com.gtnhflow.platform.runtime;

import static com.gtnhflow.platform.runtime.RuntimeTestHarness.DEFAULT_PLUGIN_ID;
import static com.gtnhflow.platform.runtime.RuntimeTestHarness.OVERWORLD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.internal.motor.MotorTaskRevocation;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.AtomicResourceScope;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskState;

final class RuntimeResourceScopeTest {

    private final ScopedMotor motor = new ScopedMotor();
    private final RuntimeTestHarness h = new RuntimeTestHarness(motor);
    private final TaskKernel kernel = h.runtime.taskKernel();
    private final TargetRef first = target(1);
    private final TargetRef second = target(2);

    private TargetRef target(int x) {
        return h.registerTarget(new BlockPos3(x, 64, 0), 1, new ResourceKey("block", OVERWORLD, "x" + x));
    }

    private TaskId submit(String name, TargetRef target, ActionKind kind, AccessCapability access,
        Map<String, String> params, ResourceKey... extra) {
        TaskId task = new TaskId(name);
        kernel.submitTask(new RuntimeTestHarness.ScriptedTask(task, DEFAULT_PLUGIN_ID, null, null, view -> {
            if (view.lastOutcome().isPresent()) return Optional.empty();
            return Optional.of(RuntimeTestHarness.atomicRequest(name + "-" + view.generation().value(),
                task, view.generation(), "step", DEFAULT_PLUGIN_ID, kind, target, access, null, null,
                new HashSet<>(Arrays.asList(extra)), params, h.clock.monotonicNanos() + 5000L));
        }));
        h.runtime.onClientTick();
        return task;
    }

    private TaskId click(String name, TargetRef target, String direction, String slot) {
        Map<String, String> params = new HashMap<>();
        params.put("operationDirection", direction);
        if (slot != null) params.put("targetSlot", slot);
        return submit(name, target, ActionKind.CONTAINER_CLICK, AccessCapability.EXTRACT, params);
    }

    @Test
    void g07BindsAliasesAndDeadlineWithoutTurningAuxiliaryLocksIntoEffects() {
        ResourceKey shared = new ResourceKey("block", OVERWORLD, "both");
        h.perception.putCanonicalResourceKey(OVERWORLD, first.position(), shared);
        motor.immediateAtomicState = ActionOutcomeState.UNKNOWN;
        submit("open", first, ActionKind.OPEN_CONTAINER, AccessCapability.OPEN, null, second.resourceKey());
        ActionPermit permit = motor.executedPermits.get(0);
        AtomicResourceScope scope = permit.resourceScope().get();
        assertEquals(shared, scope.lockBindings().get(first.resourceKey()));
        assertEquals(second.resourceKey(), scope.lockBindings().get(second.resourceKey()));
        assertEquals(Collections.singleton(shared), scope.possibleEffects());
        assertEquals(h.clock.monotonicNanos() + 5000L, permit.expiresAtMonotonicNanos());
        assertEquals(1, kernel.unresolvedRestrictions().size());
        assertEquals(shared, kernel.unresolvedRestrictions().get(0).resourceKey());
        assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        assertFalse(h.runtime.permitIssuer().consumePermit(permit, h.clock.monotonicNanos()));
    }

    @Test
    void changedPhysicalBindingFailsAtFinalGateBeforeAnySend() {
        motor.onPrecheckHook = () -> h.perception.putCanonicalResourceKey(OVERWORLD, first.position(), second.resourceKey());
        TaskId task = submit("changed", first, ActionKind.OPEN_CONTAINER, AccessCapability.OPEN, null);
        assertEquals(GateId.G07, h.runtime.runtimeTaskKernel().lastGateDecision(task).get().decidedAtGate());
        assertEquals(1, h.diagnostics.gateRejectEvents().size());
        assertEquals("[G01, G02, G03, G04, G05, G06]",
            h.diagnostics.gateRejectEvents().get(0).details().get("passedGates"));
        assertTrue(motor.executedPermits.isEmpty());
        assertTrue(h.diagnostics.activeReservations.isEmpty());
        assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
    }

    @Test
    void cancelDuringOpenOnlyRevokesThatGenerationAndIgnoresSynchronousReceipt() {
        motor.immediateAtomicState = ActionOutcomeState.PENDING;
        TaskId moving = submit("move", second, ActionKind.MOVE_TO_TARGET, AccessCapability.VIEW, null);
        TaskId opening = submit("open", first, ActionKind.OPEN_CONTAINER, AccessCapability.OPEN, null);
        ActionPermit permit = motor.executedPermits.get(0);
        motor.onScopedStop = () -> {
            assertEquals(2, h.runtime.resourceLockManager().activeLockCount());
            motor.listener.onAtomicExecutionReport(new MotorExecutionReport(permit.actionId(),
                ActionOutcomeState.CONFIRMED, "OK", "", 1L, null, null, null, null, false, h.clock.monotonicNanos()));
        };
        kernel.cancelTask(opening, "cancel");
        assertEquals(Collections.singletonList(opening), motor.revoked);
        assertEquals(TaskGeneration.INITIAL, motor.generation);
        assertEquals(h.activeSession, motor.session);
        assertTrue(motor.releasedInputReasons.isEmpty());
        assertEquals(TaskState.CANCELLED, kernel.taskSnapshot(opening).get().state());
        assertEquals(1, kernel.unresolvedRestrictions().size());
        assertEquals(1, h.runtime.runtimePermitIssuer().activeLeaseCount());
        assertEquals(1, h.runtime.resourceLockManager().activeLockCount());
        kernel.pauseTask(moving, "pause");
        assertEquals(Arrays.asList(opening, moving), motor.revoked);
        assertTrue(motor.releasedInputReasons.isEmpty());
        assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        kernel.resumeTask(moving);
        h.runtime.onClientTick();
        kernel.cancelTask(moving, "stop");
        assertEquals(TaskGeneration.INITIAL.next(), motor.generation);
        assertEquals(3, motor.revoked.size());
    }

    @Test
    void quickMoveIsReviewedTogetherWhileEachPossibleDestinationRemainsBlocked() {
        motor.immediateAtomicState = ActionOutcomeState.UNKNOWN;
        TaskId owner = click("shift", first, "SHIFT_TRANSFER", null);
        AtomicResourceScope scope = motor.executedPermits.get(0).resourceScope().get();
        assertEquals(37, scope.possibleEffects().size());
        assertEquals(1, kernel.unresolvedRestrictions().size());
        assertTrue(kernel.unresolvedRestrictions().get(0).expectedSummary().contains("0–35"));
        assertFalse(kernel.reconcileAndClearRestriction(ResourceLockManager.playerSlot(3), "one slot only"));
        for (int index : new int[]{0, 35}) {
            TaskId blocked = click("blocked-" + index, second, "PLACE_FROM_CURSOR", String.valueOf(index));
            assertEquals(GateId.G03, h.runtime.runtimeTaskKernel().lastGateDecision(blocked).get().decidedAtGate());
        }
        assertEquals(1, motor.executedPermits.size());
        kernel.cancelTask(owner, "stop");
        assertTrue(h.diagnostics.protectedWhenClosed.contains(owner));
        assertTrue(kernel.reconcileAndClearRestriction(first.resourceKey(), "checked source and backpack"));
        assertEquals(Boolean.FALSE, h.diagnostics.protection.get(owner));
        motor.immediateAtomicState = ActionOutcomeState.CONFIRMED;
        click("new", second, "PLACE_FROM_CURSOR", "35");
        assertEquals(2, motor.executedPermits.size());
        assertEquals(new HashSet<>(Arrays.asList(ResourceLockManager.PLAYER_CURSOR, ResourceLockManager.playerSlot(35))),
            motor.executedPermits.get(1).resourceScope().get().possibleEffects());
    }

    @Test
    void interruptedPickupKeepsArchiveProtectedUntilBothResourcesAreReviewed() {
        motor.immediateAtomicState = ActionOutcomeState.PENDING;
        TaskId owner = click("pickup", first, "PICKUP_TO_CURSOR", null);
        kernel.triggerEmergencyStop("stop");
        assertTrue(h.diagnostics.protectedWhenClosed.contains(owner));
        assertTrue(kernel.reconcileAndClearRestriction(first.resourceKey(), "source"));
        assertEquals(Boolean.TRUE, h.diagnostics.protection.get(owner));
        assertTrue(kernel.reconcileAndClearRestriction(ResourceLockManager.PLAYER_CURSOR, "cursor"));
        assertEquals(Boolean.FALSE, h.diagnostics.protection.get(owner));
    }

    @Test
    void retentionFailureDoesNotPreventStopOrRelease() {
        h.diagnostics.throwOnProtection = true;
        motor.immediateAtomicState = ActionOutcomeState.PENDING;
        TaskId owner = click("pickup", first, "PICKUP_TO_CURSOR", null);
        kernel.triggerEmergencyStop("stop");
        assertTrue(kernel.isEmergencyStopped());
        assertEquals(TaskState.CANCELLED, kernel.taskSnapshot(owner).get().state());
        assertEquals(2, kernel.unresolvedRestrictions().size());
        assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        assertTrue(h.diagnostics.activeReservations.isEmpty());
        assertTrue(h.diagnostics.events.stream().anyMatch(e -> "ARCHIVE_PROTECTION_FAILED".equals(e.reasonCode())));
    }

    @Test
    void aliasesResolveToTheFinalPhysicalKeyAndCyclesAreRejected() {
        ResourceLockManager manager = h.runtime.resourceLockManager();
        for (int i = 0; i < 12; i++) {
            manager.registerAlias(ResourceLockManager.playerSlot(i), ResourceLockManager.playerSlot(i + 1));
        }
        assertEquals(ResourceLockManager.playerSlot(12), manager.canonicalize(ResourceLockManager.playerSlot(0)));
        assertThrows(IllegalArgumentException.class, () ->
            manager.registerAlias(ResourceLockManager.playerSlot(12), ResourceLockManager.playerSlot(0)));
    }

    @Test
    void staleRenewalDoesNotReleaseTheNextGeneration() {
        TaskId id = submit("lease", first, ActionKind.MOVE_TO_TARGET, AccessCapability.VIEW, null);
        kernel.pauseTask(id, "pause");
        kernel.resumeTask(id);
        h.runtime.onClientTick();
        assertEquals(2, motor.startedLeases.size());
        h.runtime.permitIssuer().renewLease(motor.startedLeases.get(0), h.clock.monotonicNanos());
        assertEquals(Collections.singletonList(id), motor.revoked);
        assertTrue(motor.releasedInputReasons.isEmpty());
        assertTrue(h.runtime.runtimePermitIssuer().isLeaseActive(motor.startedLeases.get(1).leaseId()));
    }

    @Test
    void pausedUnknownCannotResumeBeforeExplicitReview() {
        motor.immediateAtomicState = ActionOutcomeState.PENDING;
        TaskId id = click("pickup", first, "PICKUP_TO_CURSOR", null);
        kernel.pauseTask(id, "pause");
        kernel.resumeTask(id);
        assertEquals(TaskState.PAUSED, kernel.taskSnapshot(id).get().state());
        assertEquals("UNRESOLVED_EFFECT", h.diagnostics.gateRejectEvents().get(0).reasonCode());
        assertEquals(1, motor.executedPermits.size());
    }

    @Test
    void invalidSlotCannotBypassResourceResolution() {
        TaskId invalid = click("invalid", first, "PLACE_FROM_CURSOR", "wrong");
        assertEquals(GateId.G03, h.runtime.runtimeTaskKernel().lastGateDecision(invalid).get().decidedAtGate());
        assertEquals("INVALID_ACTION_PARAMETER", h.diagnostics.gateRejectEvents().get(0).reasonCode());
        assertTrue(h.diagnostics.activeReservations.isEmpty());
        assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        assertTrue(motor.executedPermits.isEmpty());
    }

    private static final class ScopedMotor extends RuntimeTestHarness.StubMotorService implements MotorTaskRevocation {
        final List<TaskId> revoked = new ArrayList<>();
        SessionId session;
        TaskGeneration generation;
        Runnable onScopedStop;

        @Override
        public void revokeTask(SessionId sessionId, TaskId taskId, TaskGeneration generation, String reason) {
            this.session = sessionId;
            this.generation = generation;
            revoked.add(taskId);
            if (onScopedStop != null) {
                Runnable callback = onScopedStop;
                onScopedStop = null;
                callback.run();
            }
        }
    }
}
