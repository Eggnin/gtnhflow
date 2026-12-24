package com.gtnhflow.platform.runtime;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.permit.LeaseRenewalStatus;
import com.gtnhflow.api.internal.motor.MotorPrecheckResult;
import com.gtnhflow.api.internal.probe.ProbeCompletionEvent;
import com.gtnhflow.api.internal.probe.ProbeCompletionState;
import com.gtnhflow.api.internal.probe.ProbeQuotaDecision;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateCheckContext;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateDecisionStatus;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.gate.GateReason;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Simulation acceptance tests for A01, A02, A03, A04, and A05 (docs/ACCEPTANCE.md).
 */
final class GatePipelineAcceptanceTest {

    @Test
    void a01RejectsEachGateG01ThroughG07WithShortCircuitCleanStateAndThenPassesAllGates() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        BlockPos3 pos = new BlockPos3(10, 64, 10);
        ResourceKey res = new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "10,64,10");
        TargetRefWrapper targetHolder = new TargetRefWrapper(h.registerTarget(pos, 1L, res));
        h.perception.putTelemetry(h.freshTelemetry(
            targetHolder.ref,
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.known(Integer.valueOf(5)),
            null));

        // --- G01 rejection (EMERGENCY_STOPPED) ---
        h.runtime.taskKernel().triggerEmergencyStop("test-g01");
        TaskId tG01 = new TaskId("t-g01");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tG01, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-g01", tG01, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, targetHolder.ref, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        assertSingleGateReject(h, tG01, GateId.G01, "EMERGENCY_STOPPED");
        Assertions.assertEquals(0, h.motor.precheckCalls);
        h.runtime.taskKernel().resetEmergencyStop("clear for G02");

        // --- G02 rejection (DIAGNOSTICS_DEGRADED) ---
        h.diagnostics.health = new DiagnosticsHealthSnapshot(
            DiagnosticsHealthState.DEGRADED_HIGH_WATERMARK, 900, 1000, 0L, "high-watermark");
        TaskId tG02 = new TaskId("t-g02");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tG02, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-g02", tG02, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, targetHolder.ref, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        assertSingleGateReject(h, tG02, GateId.G02, "DIAGNOSTICS_DEGRADED");
        h.diagnostics.health = new DiagnosticsHealthSnapshot(DiagnosticsHealthState.HEALTHY, 0, 1000, 0L, "");

        // --- G03 rejection (RESOURCE_BUSY) ---
        ResourceLockHandle foreignLock = h.runtime.resourceLockManager()
            .tryAcquireGroup(new TaskId("holder"), TaskGeneration.INITIAL, Collections.singleton(res))
            .handle().get();
        TaskId tG03 = new TaskId("t-g03");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tG03, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-g03", tG03, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, targetHolder.ref, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        assertSingleGateReject(h, tG03, GateId.G03, "RESOURCE_BUSY");
        h.runtime.resourceLockManager().release(foreignLock);

        // --- G04 rejection (TARGET_CHANGED) ---
        h.perception.putTarget(new com.gtnhflow.api.publicapi.id.TargetRef(
            h.activeSession, RuntimeTestHarness.OVERWORLD, pos, null, 2L, res));
        TaskId tG04 = new TaskId("t-g04");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tG04, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-g04", tG04, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, targetHolder.ref, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        assertSingleGateReject(h, tG04, GateId.G04, "TARGET_CHANGED");
        // Restore target version 1.
        h.perception.putTarget(targetHolder.ref);

        // --- G05 rejection (plugin rule) ---
        GateCheck denyRule = new GateCheck() {

            @Override
            public String pluginId() {
                return RuntimeTestHarness.DEFAULT_PLUGIN_ID;
            }

            @Override
            public String ruleId() {
                return "no_headroom";
            }

            @Override
            public GateDecision evaluate(GateCheckContext context) {
                return GateDecision.reject(
                    GateId.G05,
                    Collections.<GateId>emptyList(),
                    new GateReason(GateId.G05, "test-plugin.no_headroom", "Denied by plugin check", null));
            }
        };
        TaskId tG05 = new TaskId("t-g05");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tG05, Collections.singletonList(denyRule), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-g05", tG05, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, targetHolder.ref, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        assertSingleGateReject(h, tG05, GateId.G05, "test-plugin.no_headroom");
        Assertions.assertEquals(0, h.motor.precheckCalls, "G05 reject must short-circuit before G06");

        // --- G06 rejection (NAV_ALL_FACES_BLOCKED) ---
        h.motor.nextPrecheck = new MotorPrecheckResult(false, "NAV_ALL_FACES_BLOCKED", "All 6 faces blocked", null);
        TaskId tG06 = new TaskId("t-g06");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tG06, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-g06", tG06, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, targetHolder.ref, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        assertSingleGateReject(h, tG06, GateId.G06, "NAV_ALL_FACES_BLOCKED");
        h.motor.nextPrecheck = new MotorPrecheckResult(true, "OK", "", null);

        // --- G07 rejection (target replaced right before G07 after passing G06) ---
        h.motor.onPrecheckHook = () -> h.perception.putTarget(new com.gtnhflow.api.publicapi.id.TargetRef(
            h.activeSession, RuntimeTestHarness.OVERWORLD, pos, null, 99L, res));
        TaskId tG07 = new TaskId("t-g07");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tG07, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-g07", tG07, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, targetHolder.ref, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        assertSingleGateReject(h, tG07, GateId.G07, "REQUEST_CHANGED");
        h.perception.putTarget(targetHolder.ref);

        // Zero physical executions across all 7 rejections!
        Assertions.assertEquals(0, h.motor.executedPermits.size());
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        Assertions.assertTrue(h.diagnostics.activeReservations.isEmpty());

        // --- Full happy path passes all 7 gates ---
        TaskId tOk = new TaskId("t-ok");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tOk, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-ok", tOk, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, targetHolder.ref, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        GateDecision okDecision = h.runtime.runtimeTaskKernel().lastGateDecision(tOk).get();
        Assertions.assertTrue(okDecision.isAllowed());
        Assertions.assertEquals(GateId.G07, okDecision.decidedAtGate());
        Assertions.assertEquals(Arrays.asList(GateId.values()), okDecision.passedGates());
        Assertions.assertEquals(1, h.motor.executedPermits.size());
        Assertions.assertEquals(0, h.diagnostics.gateRejectEvents().size());
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
    }

    @Test
    void a02InterceptsPermitReplayPermissionRevocationTargetReplacementAndExpiredOrRevokedLeases() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        BlockPos3 pos = new BlockPos3(5, 64, 5);
        ResourceKey res = new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "5,64,5");
        com.gtnhflow.api.publicapi.id.TargetRef target = h.registerTarget(pos, 1L, res);

        // 1. Atomic permit single-use & replay blocked at G07.
        TaskId tReplay = new TaskId("t-replay");
        h.runtime.taskKernel().submitTask(oneShotTask(tReplay, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-replay", tReplay, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.motor.executedPermits.size());
        ActionPermit usedPermit = h.motor.executedPermits.get(0);

        h.diagnostics.clearEvents();
        boolean replayAccepted = h.runtime.permitIssuer().consumePermit(usedPermit, h.clock.monotonicNanos());
        Assertions.assertFalse(replayAccepted, "Replaying a consumed ActionPermit must fail");
        List<DiagnosticsEvent> rejects = h.diagnostics.gateRejectEvents();
        Assertions.assertEquals(1, rejects.size());
        Assertions.assertEquals("G07", rejects.get(0).details().get("gateId"));
        Assertions.assertEquals("PERMIT_REPLAYED", rejects.get(0).reasonCode());

        // 2. Permission revoked between G02 and G07 intercepted at G07.
        h.motor.onPrecheckHook = () -> h.perception.putAccess(target, AccessCapability.OPEN, false, "REVOKED");
        TaskId tRevokedPerm = new TaskId("t-perm-revoked");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tRevokedPerm, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-perm-revoked", tRevokedPerm, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        assertSingleGateReject(h, tRevokedPerm, GateId.G07, "ACCESS_DENIED");
        h.perception.putAccess(target, AccessCapability.OPEN, true, "OK");

        // 3. Continuous movement lease expires without renewal -> immediately releases simulated inputs.
        TaskId tLeaseExpire = new TaskId("t-lease-expire");
        Map<String, String> leaseParams = new LinkedHashMap<String, String>();
        leaseParams.put("maxDurationTicks", "10");
        h.runtime.taskKernel().submitTask(oneShotTask(tLeaseExpire, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-move-1", tLeaseExpire, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.MOVE_TO_TARGET, target, AccessCapability.VIEW, null,
                EvidenceRequirement.NONE, null, leaseParams, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.motor.startedLeases.size());
        ControlLease lease = h.motor.startedLeases.get(0);
        Assertions.assertTrue(h.runtime.runtimePermitIssuer().isLeaseActive(lease.leaseId()));

        // Advance past 10 ticks (500ms) without renewing -> expiry revokes & releases simulated inputs!
        h.clock.advanceMs(600L);
        h.runtime.onClientTick();
        Assertions.assertFalse(h.runtime.runtimePermitIssuer().isLeaseActive(lease.leaseId()));
        Assertions.assertTrue(h.motor.releasedInputReasons.contains("LEASE_EXPIRED"));
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());

        // 4. Continuous lease mid-flight renewal succeeds when valid, then revokes when target changes.
        TaskId tLeaseMid = new TaskId("t-lease-mid");
        h.runtime.taskKernel().submitTask(oneShotTask(tLeaseMid, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-move-2", tLeaseMid, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.MOVE_TO_TARGET, target, AccessCapability.VIEW, null,
                EvidenceRequirement.NONE, null, leaseParams, 0L))));
        h.runtime.onClientTick();
        ControlLease lease2 = h.motor.startedLeases.get(1);
        h.clock.advanceMs(250L);
        Assertions.assertEquals(
            LeaseRenewalStatus.RENEWED,
            h.runtime.permitIssuer().renewLease(lease2, h.clock.monotonicNanos()));

        // Replace target mid-flight -> lightweight renewal detects deviation & stops inputs!
        h.perception.putTarget(new com.gtnhflow.api.publicapi.id.TargetRef(
            h.activeSession, RuntimeTestHarness.OVERWORLD, pos, null, 2L, res));
        int releasesBefore = h.motor.releasedInputReasons.size();
        Assertions.assertEquals(
            LeaseRenewalStatus.REVOKED_CONDITION_DEVIATED,
            h.runtime.permitIssuer().renewLease(lease2, h.clock.monotonicNanos()));
        Assertions.assertTrue(h.motor.releasedInputReasons.size() > releasesBefore);
    }

    @Test
    void a03SkipsNonApplicableFieldsReleasesLockBeforeProbeAndWakesOnceWithNewActionId() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        BlockPos3 pos = new BlockPos3(20, 64, 20);
        ResourceKey res = new ResourceKey("machine", RuntimeTestHarness.OVERWORLD, "20,64,20");
        com.gtnhflow.api.publicapi.id.TargetRef target = h.registerTarget(pos, 1L, res);

        // 1. Pre-move and pre-open do NOT require an open container window; idle device with
        // NOT_APPLICABLE progressTicks passes G04 cleanly.
        h.perception.putTelemetry(h.freshTelemetry(
            target,
            EvidenceValue.known(Boolean.FALSE),
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.notApplicable("idle_machine"),
            null));
        EvidenceRequirement idleReq = new EvidenceRequirement(
            new java.util.LinkedHashSet<String>(Arrays.asList("allowedToWork", "progressTicks")),
            2000L,
            null,
            true);
        TaskId tIdle = new TaskId("t-idle");
        h.runtime.taskKernel().submitTask(oneShotTask(tIdle, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-open-idle", tIdle, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                idleReq, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.motor.executedPermits.size());
        Assertions.assertEquals(0, h.probePort.dispatchedProbes.size());

        // 2. PreviewGates is strictly side-effect-free (no locks, no probes, no reservations).
        h.clock.advanceMs(5000L); // Telemetry is now stale!
        ActionRequest stalePreviewReq = RuntimeTestHarness.atomicRequest(
            "act-preview", new TaskId("t-preview"), TaskGeneration.INITIAL, "s1",
            RuntimeTestHarness.DEFAULT_PLUGIN_ID, ActionKind.OPEN_CONTAINER, target,
            AccessCapability.OPEN, null, idleReq, null, null, 0L);
        GateDecision preview = h.runtime.taskKernel().previewGates(stalePreviewReq, Collections.<GateCheck>emptyList());
        Assertions.assertEquals(GateDecisionStatus.DEFER_FOR_REFRESH, preview.status());
        Assertions.assertEquals(0, h.probePort.dispatchedProbes.size());
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        Assertions.assertTrue(h.diagnostics.activeReservations.isEmpty());

        // 3. Stale required telemetry on live task -> G04 defers, releases G03 lock & unused
        // reservation, derives ACTIVE_PROBE targeting SAME resource without self-deadlock, then
        // wakes ONCE with fresh ActionId linked to original ActionId.
        TaskId tRefresh = new TaskId("t-refresh");
        h.runtime.taskKernel().submitTask(oneShotTask(tRefresh, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-needs-refresh", tRefresh, view.generation(), "s-probe", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                idleReq, null, null, h.clock.monotonicNanos() + 10_000_000_000L))));
        h.runtime.onClientTick();

        // Task is WAITING with SAME generation; original action NOT sent; probe dispatched on SAME target!
        TaskSnapshot waitingSnap = h.runtime.taskKernel().taskSnapshot(tRefresh).get();
        Assertions.assertEquals(TaskState.WAITING, waitingSnap.state());
        Assertions.assertEquals(TaskGeneration.INITIAL, waitingSnap.generation());
        Assertions.assertEquals(1, h.motor.executedPermits.size(), "Original action must remain NOT_SENT while probing");
        Assertions.assertEquals(1, h.probePort.dispatchedProbes.size());
        Assertions.assertFalse(
            h.diagnostics.activeReservations.contains(new ActionId("act-needs-refresh")),
            "Unused diagnostics reservation for original action must be released before waiting");

        ActionPermit probePermit = h.probePort.dispatchedProbes.get(0);
        Assertions.assertEquals(ActionKind.ACTIVE_PROBE, probePermit.actionKind());
        Assertions.assertEquals(target.resourceKey(), probePermit.targetRef().resourceKey());

        // Deliver fresh telemetry and complete probe -> wakes ONCE and re-enters G01 with new ActionId!
        TargetTelemetrySnapshot refreshedSnap = h.freshTelemetry(
            target,
            EvidenceValue.known(Boolean.FALSE),
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.notApplicable("idle_machine"),
            null);
        h.perception.putTelemetry(refreshedSnap);
        ProbeCompletionEvent completion = new ProbeCompletionEvent(
            probePermit.actionId(),
            h.activeSession,
            target,
            ProbeCompletionState.COMPLETED_FRESH,
            "OK",
            "Refreshed via WAILA",
            refreshedSnap,
            h.clock.monotonicNanos());
        h.probePort.listener.onProbeCompleted(completion);

        Assertions.assertEquals(2, h.motor.executedPermits.size(), "Woken action must pass G01-G07 and execute");
        ActionPermit wokenPermit = h.motor.executedPermits.get(1);
        Assertions.assertNotEquals("act-needs-refresh", wokenPermit.actionId().value());
        Assertions.assertTrue(wokenPermit.actionId().previousActionId().isPresent());
        Assertions.assertEquals("act-needs-refresh", wokenPermit.actionId().previousActionId().get().value());
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());

        // Duplicate late completion must NOT wake a second time.
        h.probePort.listener.onProbeCompleted(completion);
        Assertions.assertEquals(2, h.motor.executedPermits.size());

        // 4. Passive crosshair match reuses passive refresh with ZERO active probe packets sent!
        h.clock.advanceMs(5000L);
        h.probePort.quotaDecision = new ProbeQuotaDecision(true, true, true, "PASSIVE_MATCH", "", null);
        TaskId tPassive = new TaskId("t-passive");
        h.runtime.taskKernel().submitTask(oneShotTask(tPassive, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-passive", tPassive, view.generation(), "s-pass", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                idleReq, null, null, h.clock.monotonicNanos() + 10_000_000_000L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(TaskState.WAITING, h.runtime.taskKernel().taskSnapshot(tPassive).get().state());
        Assertions.assertEquals(1, h.probePort.dispatchedProbes.size(), "Passive match must not send active probe");

        h.perception.putTelemetry(h.freshTelemetry(
            target,
            EvidenceValue.known(Boolean.FALSE),
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.notApplicable("idle_machine"),
            null));
        h.runtime.onClientTick();
        Assertions.assertEquals(3, h.motor.executedPermits.size());
    }

    @Test
    void a04RejectsDuplicateRulesThrowingRulesAndUnverifiableBatchClicksWithDiagnostics() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        BlockPos3 pos = new BlockPos3(30, 64, 30);
        ResourceKey res = new ResourceKey("container", RuntimeTestHarness.OVERWORLD, "30,64,30");
        com.gtnhflow.api.publicapi.id.TargetRef target = h.registerTarget(pos, 1L, res);

        // 1. Duplicate rule registration rejected at G05.
        GateCheck dup1 = allowRule(RuntimeTestHarness.DEFAULT_PLUGIN_ID, "same_rule");
        GateCheck dup2 = allowRule(RuntimeTestHarness.DEFAULT_PLUGIN_ID, "same_rule");
        TaskId tDup = new TaskId("t-dup-rule");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tDup, Arrays.asList(dup1, dup2), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-dup", tDup, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        assertSingleGateReject(h, tDup, GateId.G05, "DUPLICATE_GATE_RULE");

        // 2. Throwing rule rejected at G05 and recorded as UNCAUGHT_ERROR + GATE_REJECT.
        GateCheck throwingRule = new GateCheck() {

            @Override
            public String pluginId() {
                return RuntimeTestHarness.DEFAULT_PLUGIN_ID;
            }

            @Override
            public String ruleId() {
                return "boom_rule";
            }

            @Override
            public GateDecision evaluate(GateCheckContext context) {
                throw new IllegalStateException("Simulated plugin rule bug");
            }
        };
        TaskId tThrow = new TaskId("t-throw-rule");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tThrow, Collections.singletonList(throwingRule), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-throw", tThrow, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick();
        assertSingleGateReject(h, tThrow, GateId.G05, "GATE_RULE_EXCEPTION");
        Assertions.assertEquals(1, h.diagnostics.eventsOfCategory(DiagCategory.UNCAUGHT_ERROR).size());

        // 3. Unverifiable batch click rejected at G02.
        Map<String, String> batchParams = new LinkedHashMap<String, String>();
        batchParams.put("clickCount", "16");
        TaskId tBatch = new TaskId("t-batch-click");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tBatch, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-batch", tBatch, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.CONTAINER_CLICK, target, AccessCapability.EXTRACT, null,
                EvidenceRequirement.NONE, null, batchParams, 0L))));
        h.runtime.onClientTick();
        assertSingleGateReject(h, tBatch, GateId.G02, "UNVERIFIABLE_BATCH_ACTION");
        Assertions.assertEquals(0, h.motor.executedPermits.size());
    }

    @Test
    void a05HandlesNoAdapterProbeRejectionMissingFieldsTimeoutAndLateRepliesAfterPauseOrStop() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        BlockPos3 pos = new BlockPos3(40, 64, 40);
        ResourceKey res = new ResourceKey("machine", RuntimeTestHarness.OVERWORLD, "40,64,40");
        com.gtnhflow.api.publicapi.id.TargetRef target = h.registerTarget(pos, 1L, res);
        EvidenceRequirement reqEvidence = new EvidenceRequirement(
            Collections.singleton("allowedToWork"),
            2000L,
            null,
            true);

        // 1. No adapter available -> NO probe sent, rejected cleanly at G04.
        h.probePort.quotaDecision = new ProbeQuotaDecision(false, false, false, "NO_ADAPTER", "WAILA absent", null);
        TaskId tNoAdapter = new TaskId("t-no-adapter");
        h.diagnostics.clearEvents();
        h.runtime.taskKernel().submitTask(oneShotTask(tNoAdapter, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-no-adapter", tNoAdapter, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                reqEvidence, null, null, 0L))));
        h.runtime.onClientTick();
        assertSingleGateReject(h, tNoAdapter, GateId.G04, "EVIDENCE_UNKNOWN");
        Assertions.assertEquals(0, h.probePort.dispatchedProbes.size());
        Assertions.assertEquals(0, h.motor.executedPermits.size());

        // 2. Adapter available but probe rejected at G06 (PROBE_LIMIT) -> waiting ends with failure, no leaks.
        h.probePort.quotaDecision = new ProbeQuotaDecision(false, true, false, "PROBE_LIMIT", "Cooldown active", null);
        TaskId tProbeLimit = new TaskId("t-probe-limit");
        h.runtime.taskKernel().submitTask(oneShotTask(tProbeLimit, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-probe-limit", tProbeLimit, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                reqEvidence, null, null, 0L))));
        h.runtime.onClientTick();
        TaskSnapshot limitSnap = h.runtime.taskKernel().taskSnapshot(tProbeLimit).get();
        Assertions.assertEquals(TaskState.FAILED, limitSnap.state());
        Assertions.assertEquals("PROBE_LIMIT", limitSnap.terminalReasonCode().get());
        Assertions.assertEquals(0, h.probePort.dispatchedProbes.size());
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        Assertions.assertTrue(h.diagnostics.activeReservations.isEmpty());

        // 3. Probe succeeds but required field STILL missing -> ends with failure, zero 2nd probe!
        h.probePort.quotaDecision = new ProbeQuotaDecision(true, true, false, "OK", "", null);
        TaskId tStillMissing = new TaskId("t-still-missing");
        h.runtime.taskKernel().submitTask(oneShotTask(tStillMissing, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-still-missing", tStillMissing, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                reqEvidence, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.probePort.dispatchedProbes.size());
        ActionPermit missingProbe = h.probePort.dispatchedProbes.get(0);
        TargetTelemetrySnapshot incompleteSnap = h.freshTelemetry(
            target,
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.unknown("still_absent"),
            EvidenceValue.notApplicable("idle"),
            null);
        h.perception.putTelemetry(incompleteSnap);
        h.probePort.listener.onProbeCompleted(new ProbeCompletionEvent(
            missingProbe.actionId(),
            h.activeSession,
            target,
            ProbeCompletionState.COMPLETED_FRESH,
            "OK",
            "",
            incompleteSnap,
            h.clock.monotonicNanos()));
        Assertions.assertEquals(TaskState.FAILED, h.runtime.taskKernel().taskSnapshot(tStillMissing).get().state());
        Assertions.assertEquals(1, h.probePort.dispatchedProbes.size(), "Must NOT trigger a second probe");
        Assertions.assertEquals(0, h.motor.executedPermits.size());

        // 4. Probe timeout -> ends waiting with PROBE_TIMEOUT, releases probe lock, zero action sent.
        TaskId tTimeout = new TaskId("t-probe-timeout");
        h.runtime.taskKernel().submitTask(oneShotTask(tTimeout, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-timeout", tTimeout, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                reqEvidence, null, null, 0L))));
        h.runtime.onClientTick();
        Assertions.assertEquals(TaskState.WAITING, h.runtime.taskKernel().taskSnapshot(tTimeout).get().state());
        h.clock.advanceMs(4000L);
        h.runtime.onClientTick();
        TaskSnapshot timeoutSnap = h.runtime.taskKernel().taskSnapshot(tTimeout).get();
        Assertions.assertEquals(TaskState.FAILED, timeoutSnap.state());
        Assertions.assertEquals("PROBE_TIMEOUT", timeoutSnap.terminalReasonCode().get());
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());

        // 5. Task PAUSED while waiting -> late probe reply MUST NOT wake paused task.
        TaskId tPauseWait = new TaskId("t-pause-wait");
        h.runtime.taskKernel().submitTask(oneShotTask(tPauseWait, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-pause-wait", tPauseWait, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                reqEvidence, null, null, 0L))));
        h.runtime.onClientTick();
        ActionPermit pauseProbe = h.probePort.dispatchedProbes.get(h.probePort.dispatchedProbes.size() - 1);
        h.runtime.taskKernel().pauseTask(tPauseWait, "player paused");
        Assertions.assertEquals(TaskState.PAUSED, h.runtime.taskKernel().taskSnapshot(tPauseWait).get().state());

        TargetTelemetrySnapshot goodSnap = h.freshTelemetry(
            target,
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.notApplicable("idle"),
            null);
        h.perception.putTelemetry(goodSnap);
        h.probePort.listener.onProbeCompleted(new ProbeCompletionEvent(
            pauseProbe.actionId(),
            h.activeSession,
            target,
            ProbeCompletionState.COMPLETED_FRESH,
            "OK",
            "",
            goodSnap,
            h.clock.monotonicNanos()));
        Assertions.assertEquals(TaskState.PAUSED, h.runtime.taskKernel().taskSnapshot(tPauseWait).get().state());
        Assertions.assertEquals(0, h.motor.executedPermits.size());

        // 6. Task EMERGENCY STOPPED while waiting -> late probe reply MUST NOT wake stopped task.
        h.perception.putTelemetry(incompleteSnap);
        TaskId tStopWait = new TaskId("t-stop-wait");
        h.runtime.taskKernel().submitTask(oneShotTask(tStopWait, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-stop-wait", tStopWait, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                reqEvidence, null, null, 0L))));
        h.runtime.onClientTick();
        ActionPermit stopProbe = h.probePort.dispatchedProbes.get(h.probePort.dispatchedProbes.size() - 1);
        h.runtime.taskKernel().triggerEmergencyStop("stop during probe");
        Assertions.assertEquals(TaskState.CANCELLED, h.runtime.taskKernel().taskSnapshot(tStopWait).get().state());

        h.perception.putTelemetry(goodSnap);
        h.probePort.listener.onProbeCompleted(new ProbeCompletionEvent(
            stopProbe.actionId(),
            h.activeSession,
            target,
            ProbeCompletionState.COMPLETED_FRESH,
            "OK",
            "",
            goodSnap,
            h.clock.monotonicNanos()));
        Assertions.assertEquals(TaskState.CANCELLED, h.runtime.taskKernel().taskSnapshot(tStopWait).get().state());
        Assertions.assertEquals(0, h.motor.executedPermits.size());
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());

        // 7. Same generation + same step may auto-refresh at most ONCE; re-check does not reset count or deadline.
        h.runtime.taskKernel().resetEmergencyStop("clear for single-refresh-bound test");
        h.perception.putTelemetry(incompleteSnap);
        TaskId tMaxOnce = new TaskId("t-max-once");
        long fixedDeadline = h.clock.monotonicNanos() + 20_000_000_000L;
        h.runtime.taskKernel().submitTask(oneShotTask(tMaxOnce, Collections.<GateCheck>emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "act-max-once", tMaxOnce, view.generation(), "same-step", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                reqEvidence, null, null, fixedDeadline))));
        h.runtime.onClientTick();
        int probesBeforeWake = h.probePort.dispatchedProbes.size();
        ActionPermit firstProbe = h.probePort.dispatchedProbes.get(probesBeforeWake - 1);

        // Complete probe with fresh snapshot in the event, while WorldPerception still holds stale data
        // so re-entering G01->G04 hits stale telemetry again: MUST reject at G04 with REFRESH_LIMIT_REACHED
        // and MUST NOT dispatch a second probe!
        h.diagnostics.clearEvents();
        h.probePort.listener.onProbeCompleted(new ProbeCompletionEvent(
            firstProbe.actionId(),
            h.activeSession,
            target,
            ProbeCompletionState.COMPLETED_FRESH,
            "OK",
            "",
            goodSnap,
            h.clock.monotonicNanos()));

        Assertions.assertEquals(
            probesBeforeWake,
            h.probePort.dispatchedProbes.size(),
            "Re-check must NEVER reset auto-refresh count or dispatch a second probe");
        GateDecision recheckDecision = h.runtime.runtimeTaskKernel().lastGateDecision(tMaxOnce).get();
        Assertions.assertEquals(GateDecisionStatus.REJECT, recheckDecision.status());
        Assertions.assertEquals(GateId.G04, recheckDecision.decidedAtGate());
        Assertions.assertEquals(
            "REFRESH_LIMIT_REACHED",
            recheckDecision.reason().get().measuredValues().get("refreshBlockedReason"));
        Assertions.assertEquals(0, h.motor.executedPermits.size());
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        Assertions.assertTrue(h.diagnostics.activeReservations.isEmpty());
    }

    private static void assertSingleGateReject(
        RuntimeTestHarness h,
        TaskId taskId,
        GateId expectedGate,
        String expectedReason) {
        GateDecision decision = h.runtime.runtimeTaskKernel().lastGateDecision(taskId).get();
        Assertions.assertEquals(GateDecisionStatus.REJECT, decision.status());
        Assertions.assertEquals(expectedGate, decision.decidedAtGate());
        Assertions.assertEquals(expectedReason, decision.reason().get().reasonCode());

        List<DiagnosticsEvent> rejects = h.diagnostics.gateRejectEvents();
        Assertions.assertEquals(1, rejects.size(), "Expected exactly one primary GATE_REJECT event");
        Assertions.assertEquals(expectedGate.name(), rejects.get(0).details().get("gateId"));
        Assertions.assertEquals(expectedReason, rejects.get(0).reasonCode());
        Assertions.assertTrue(
            h.diagnostics.activeReservations.isEmpty(),
            "Unused diagnostics reservation must be released after gate rejection");
    }

    @Test
    void uiStopsLeaseAndReentrantProbeWakeupButPreservesQueuedTasks() {
        RuntimeTestHarness h = new RuntimeTestHarness();
        TargetRef move = h.registerTarget(new BlockPos3(1, 64, 1), 1L,
            new ResourceKey("target", RuntimeTestHarness.OVERWORLD, "move"));
        TargetRef target = h.registerTarget(new BlockPos3(2, 64, 1), 1L,
            new ResourceKey("target", RuntimeTestHarness.OVERWORLD, "refresh"));
        TaskId moving = new TaskId("moving");
        h.runtime.taskKernel().submitTask(oneShotTask(moving, Collections.emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "move", moving, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.MOVE_TO_TARGET, move, AccessCapability.VIEW, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        TaskId waiting = submitRefresh(h, target);
        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.motor.startedLeases.size());
        ActionPermit probe = h.probePort.dispatchedProbes.get(0);
        TargetTelemetrySnapshot fresh = h.freshTelemetry(target, EvidenceValue.known(false),
            EvidenceValue.known(true), EvidenceValue.known(0), null);
        h.perception.putTelemetry(fresh);
        ProbeCompletionEvent reply = new ProbeCompletionEvent(probe.actionId(), h.activeSession, target,
            ProbeCompletionState.COMPLETED_FRESH, "OK", "", fresh, h.clock.monotonicNanos());
        h.motor.onReleaseHook = () -> h.probePort.listener.onProbeCompleted(reply);

        TaskId queued = new TaskId("queued");
        h.runtime.taskKernel().submitTask(oneShotTask(queued, Collections.emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "queued-open", queued, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null,
                EvidenceRequirement.NONE, null, null, 0L))));
        h.runtime.onClientTick(false);
        h.probePort.listener.onProbeCompleted(reply);
        h.runtime.onClientTick(false);
        Assertions.assertEquals(3, h.probePort.tickCount);
        Assertions.assertTrue(h.motor.releasedInputReasons.contains("UI_DISPATCH_PAUSED"));
        Assertions.assertEquals(0, h.runtime.runtimePermitIssuer().activeLeaseCount());
        Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        Assertions.assertTrue(h.diagnostics.activeReservations.isEmpty());
        Assertions.assertEquals(TaskState.PAUSED, h.runtime.taskKernel().taskSnapshot(moving).get().state());
        Assertions.assertEquals(TaskState.PAUSED, h.runtime.taskKernel().taskSnapshot(waiting).get().state());
        Assertions.assertEquals(TaskState.QUEUED, h.runtime.taskKernel().taskSnapshot(queued).get().state());
        Assertions.assertTrue(h.motor.executedPermits.isEmpty());
        h.runtime.onClientTick();
        Assertions.assertEquals(1, h.motor.executedPermits.size());
        Assertions.assertEquals("queued-open", h.motor.executedPermits.get(0).actionId().value());
        Assertions.assertEquals(1, h.motor.startedLeases.size());
    }

    @Test
    void uiPausesBothRefreshModesWithoutDiscardingTimeoutsOrIssuingNewProbes() {
        for (boolean passive : new boolean[] { false, true }) {
            for (boolean expired : new boolean[] { false, true }) {
                RuntimeTestHarness h = new RuntimeTestHarness();
                TargetRef target = h.registerTarget(new BlockPos3(1, 64, 1), 1L,
                    new ResourceKey("target", RuntimeTestHarness.OVERWORLD, "refresh"));
                h.probePort.quotaDecision = new ProbeQuotaDecision(true, true, passive, "OK", "", null);
                TaskId waiting = submitRefresh(h, target);
                h.runtime.onClientTick(false);
                Assertions.assertTrue(h.probePort.dispatchedProbes.isEmpty());
                h.runtime.onClientTick(true);
                Assertions.assertEquals(TaskState.WAITING, h.runtime.taskKernel().taskSnapshot(waiting).get().state());
                if (expired) h.clock.advanceMs(4000L);
                TargetTelemetrySnapshot fresh = h.freshTelemetry(target, EvidenceValue.known(false),
                    EvidenceValue.known(true), EvidenceValue.known(0), null);
                h.perception.putTelemetry(fresh);
                h.runtime.onClientTick(false);
                if (!passive) {
                    h.probePort.listener.onProbeCompleted(new ProbeCompletionEvent(
                        h.probePort.dispatchedProbes.get(0).actionId(), h.activeSession, target,
                        ProbeCompletionState.COMPLETED_FRESH, "OK", "", fresh, h.clock.monotonicNanos()));
                }
                h.runtime.onClientTick();
                TaskSnapshot result = h.runtime.taskKernel().taskSnapshot(waiting).get();
                Assertions.assertEquals(expired ? TaskState.FAILED : TaskState.PAUSED, result.state());
                if (expired) Assertions.assertEquals("PROBE_TIMEOUT", result.terminalReasonCode().get());
                Assertions.assertEquals(passive ? 0 : 1, h.probePort.dispatchedProbes.size());
                Assertions.assertTrue(h.motor.executedPermits.isEmpty());
                Assertions.assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
                Assertions.assertTrue(h.diagnostics.activeReservations.isEmpty());
            }
        }
    }

    private static TaskId submitRefresh(RuntimeTestHarness h, TargetRef target) {
        TaskId task = new TaskId("refresh");
        EvidenceRequirement required = new EvidenceRequirement(Collections.singleton("allowedToWork"), 2000L, null, true);
        h.runtime.taskKernel().submitTask(oneShotTask(task, Collections.emptyList(), view ->
            Optional.of(RuntimeTestHarness.atomicRequest(
                "needs-refresh", task, view.generation(), "s1", RuntimeTestHarness.DEFAULT_PLUGIN_ID,
                ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null, required, null, null, 0L))));
        return task;
    }

    private static GateCheck allowRule(final String pluginId, final String ruleId) {
        return new GateCheck() {

            @Override
            public String pluginId() {
                return pluginId;
            }

            @Override
            public String ruleId() {
                return ruleId;
            }

            @Override
            public GateDecision evaluate(GateCheckContext context) {
                return GateDecision.allow(GateId.G05, Collections.<GateId>emptyList());
            }
        };
    }

    private static RuntimeTestHarness.ScriptedTask oneShotTask(
        TaskId taskId,
        List<GateCheck> checks,
        RuntimeTestHarness.ActionSupplier supplier) {
        AtomicInteger count = new AtomicInteger(0);
        return new RuntimeTestHarness.ScriptedTask(
            taskId,
            RuntimeTestHarness.DEFAULT_PLUGIN_ID,
            null,
            checks,
            view -> {
                if (count.getAndIncrement() == 0) {
                    return supplier.next(view);
                }
                return Optional.empty();
            });
    }

    private static final class TargetRefWrapper {

        final com.gtnhflow.api.publicapi.id.TargetRef ref;

        private TargetRefWrapper(com.gtnhflow.api.publicapi.id.TargetRef ref) {
            this.ref = ref;
        }
    }
}
