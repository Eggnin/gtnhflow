package com.gtnhflow.bootstrap;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonObject;
import com.gtnhflow.api.internal.motor.ControlLeaseReport;
import com.gtnhflow.api.internal.motor.ControlLeaseState;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.permit.LeaseRenewalStatus;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.runtime.RuntimeConfig;

/**
 * End-to-end Stage 1 integration suite combining the real {@code PlatformRuntime} and the real
 * {@code BlackBoxDiagnosticsSink} on disk (no mocked runtime or mocked sink).
 */
final class Stage1RuntimeDiagnosticsIntegrationTest {

    @TempDir
    Path tempDir;

    @Test
    void worldSessionSwitchAndCloseAvoidDuplicateDirectoriesAndPreserveMonotonicSequence() throws Exception {
        try (Stage1IntegrationTestHarness h = new Stage1IntegrationTestHarness(tempDir, null, null, null, true, true)) {

            SessionId overworldSession = h
                .joinWorld(Stage1IntegrationTestHarness.DEFAULT_WORLD, Stage1IntegrationTestHarness.OVERWORLD);
            h.clock.advanceMs(100L);
            SessionId netherSession = h.switchDimension(Stage1IntegrationTestHarness.NETHER);
            h.clock.advanceMs(100L);
            h.runtime.sessionManager()
                .endSession("CLIENT_DISCONNECT");

            Assertions.assertTrue(h.diagnostics.flush(3_000L));

            List<Path> worldDirs = Stage1IntegrationTestHarness.listSubdirectories(tempDir.resolve("world-sessions"));
            Assertions.assertEquals(
                2,
                worldDirs.size(),
                "Joining Overworld and switching to Nether must create strictly 2 world-session directories (no double open)");

            for (Path dir : worldDirs) {
                List<JsonObject> records = Stage1IntegrationTestHarness.readJsonLines(dir.resolve("timeline.jsonl"));
                Assertions.assertFalse(records.isEmpty(), "Expected timeline records in " + dir);
                long prevSeq = 0L;
                int openCount = 0;
                int closeCount = 0;
                for (JsonObject record : records) {
                    long seq = record.get("sequenceNumber")
                        .getAsLong();
                    Assertions.assertTrue(seq > prevSeq, "Authoritative sequenceNumber must strictly increase");
                    prevSeq = seq;
                    String code = record.get("reasonCode")
                        .getAsString();
                    if ("WORLD_SESSION_OPENED".equals(code)) {
                        openCount++;
                    } else if ("WORLD_SESSION_CLOSED".equals(code)) {
                        closeCount++;
                    }
                }
                Assertions.assertEquals(1, openCount, "Each world session directory must open exactly once: " + dir);
                Assertions.assertEquals(1, closeCount, "Each world session directory must close exactly once: " + dir);
            }

            Assertions.assertNotEquals(overworldSession, netherSession);
        }
    }

    @Test
    void fullStage1ClosedLoopAndVerbatimPermitTokenAndHolderTokenIdOnDisk() throws Exception {
        try (Stage1IntegrationTestHarness h = new Stage1IntegrationTestHarness(tempDir, null, null, null, true, true)) {

            h.joinWorld(Stage1IntegrationTestHarness.DEFAULT_WORLD, Stage1IntegrationTestHarness.OVERWORLD);

            BlockPos3 targetPos = new BlockPos3(10, 64, -20);
            ResourceKey targetResource = new ResourceKey(
                "container",
                Stage1IntegrationTestHarness.OVERWORLD,
                "10,64,-20");
            TargetRef target = h.registerAuthorizedTarget(targetPos, 1L, targetResource);

            // Step 1: Continuous ControlLease (MOVE_TO) -> renew -> complete;
            // Step 2: Atomic OPEN_CONTAINER needing fresh telemetry -> G04 ACTIVE_PROBE refresh -> execute & confirm.
            EvidenceRequirement needTelemetry = new EvidenceRequirement(
                Collections.singleton("allowedToWork"),
                2_000L,
                null,
                true);
            h.probePort.dispatchState = ActionOutcomeState.CONFIRMED;
            h.probePort.onDispatchHook = () -> h.perception.putTelemetry(h.freshTelemetry(target, true));

            AtomicInteger stepIndex = new AtomicInteger(0);
            TaskId mainTaskId = new TaskId("task-stage1-loop");
            h.runtime.taskKernel()
                .submitTask(
                    new Stage1IntegrationTestHarness.ScriptedTask(
                        mainTaskId,
                        Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                        "Stage 1 closed-loop verification task",
                        Collections.singleton(targetResource),
                        view -> {
                            int idx = stepIndex.getAndIncrement();
                            if (idx == 0) {
                                Map<String, String> leaseParams = Collections.singletonMap("maxDurationTicks", "20");
                                return Optional.of(
                                    Stage1IntegrationTestHarness.request(
                                        "act-move-1",
                                        mainTaskId,
                                        view.generation(),
                                        "step-move",
                                        Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                                        ActionKind.MOVE_TO_TARGET,
                                        target,
                                        AccessCapability.VIEW,
                                        EvidenceRequirement.NONE,
                                        leaseParams));
                            }
                            if (idx == 1) {
                                return Optional.of(
                                    Stage1IntegrationTestHarness.request(
                                        "act-open-2",
                                        mainTaskId,
                                        view.generation(),
                                        "step-open",
                                        Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                                        ActionKind.OPEN_CONTAINER,
                                        target,
                                        AccessCapability.OPEN,
                                        needTelemetry,
                                        null));
                            }
                            return Optional.empty();
                        }));

            // Tick 1: starts ControlLease
            h.runtime.onClientTick();
            Assertions.assertEquals(1, h.motor.startedLeases.size());
            ControlLease activeLease = h.motor.startedLeases.get(0);

            // Renew lease cleanly
            h.clock.advanceMs(250L);
            Assertions.assertEquals(
                LeaseRenewalStatus.RENEWED,
                h.runtime.permitIssuer()
                    .renewLease(activeLease, h.clock.monotonicNanos()));

            // Report lease completion back to runtime
            h.motor.listener.onControlLeaseReport(
                new ControlLeaseReport(
                    activeLease.leaseId(),
                    activeLease.taskId(),
                    activeLease.generation(),
                    activeLease.actionKind(),
                    ControlLeaseState.COMPLETED,
                    "ARRIVED",
                    "Arrived at target",
                    new BlockPos3(0, 64, 0),
                    targetPos,
                    targetPos,
                    Integer.valueOf(0),
                    null,
                    h.clock.monotonicNanos()));

            // Tick 2: step 2 triggers G04 auto-probe -> wakes -> passes G01-G07 -> executes atomic permit -> CONFIRMED
            // Tick 3: task observes CONFIRMED outcome, returns empty -> transitions to SUCCEEDED
            h.clock.advanceMs(50L);
            h.runtime.onClientTick();
            h.runtime.onClientTick();

            TaskSnapshot mainSnap = h.runtime.taskKernel()
                .taskSnapshot(mainTaskId)
                .orElseThrow(AssertionError::new);
            Assertions.assertEquals(TaskState.SUCCEEDED, mainSnap.state());
            Assertions.assertEquals(1, h.probePort.dispatchedProbes.size());
            Assertions.assertEquals(1, h.motor.executedPermits.size());
            Assertions.assertEquals(
                0,
                h.runtime.resourceLockManager()
                    .activeLockCount());

            // Replay the consumed atomic permit to trigger real G07 PERMIT_REPLAY carrying permitToken
            ActionPermit consumedPermit = h.motor.executedPermits.get(0);
            Assertions.assertFalse(
                h.runtime.permitIssuer()
                    .consumePermit(consumedPermit, h.clock.monotonicNanos()),
                "Replaying a consumed ActionPermit must fail at G07");

            // Create real G03 RESOURCE_BUSY conflict to emit real holderTokenId into BlackBoxDiagnosticsSink
            h.motor.immediateAtomicState = ActionOutcomeState.PENDING;
            TaskId holderTaskId = new TaskId("task-lock-holder");
            AtomicInteger holderSteps = new AtomicInteger(0);
            h.runtime.taskKernel()
                .submitTask(
                    new Stage1IntegrationTestHarness.ScriptedTask(
                        holderTaskId,
                        Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                        "Lock holder task",
                        Collections.singleton(targetResource),
                        view -> holderSteps.getAndIncrement() == 0 ? Optional.of(
                            Stage1IntegrationTestHarness.request(
                                "act-holder",
                                holderTaskId,
                                view.generation(),
                                "s-hold",
                                Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                                ActionKind.CONTAINER_CLICK,
                                target,
                                AccessCapability.EXTRACT,
                                EvidenceRequirement.NONE,
                                null))
                            : Optional.<com.gtnhflow.api.publicapi.action.ActionRequest>empty()));
            h.runtime.onClientTick();
            Assertions.assertEquals(
                1,
                h.runtime.resourceLockManager()
                    .activeLockCount());

            TaskId contenderTaskId = new TaskId("task-lock-contender");
            AtomicInteger contenderSteps = new AtomicInteger(0);
            h.runtime.taskKernel()
                .submitTask(
                    new Stage1IntegrationTestHarness.ScriptedTask(
                        contenderTaskId,
                        Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                        "Lock contender task",
                        Collections.singleton(targetResource),
                        view -> contenderSteps.getAndIncrement() == 0 ? Optional.of(
                            Stage1IntegrationTestHarness.request(
                                "act-contender",
                                contenderTaskId,
                                view.generation(),
                                "s-contend",
                                Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                                ActionKind.OPEN_CONTAINER,
                                target,
                                AccessCapability.OPEN,
                                EvidenceRequirement.NONE,
                                null))
                            : Optional.<com.gtnhflow.api.publicapi.action.ActionRequest>empty()));
            h.runtime.onClientTick();
            h.runtime.onClientTick();

            TaskSnapshot contenderSnap = h.runtime.taskKernel()
                .taskSnapshot(contenderTaskId)
                .orElseThrow(AssertionError::new);
            Assertions.assertEquals(TaskState.FAILED, contenderSnap.state());
            Assertions.assertEquals(
                "RESOURCE_BUSY",
                contenderSnap.terminalReasonCode()
                    .orElse(""));

            // Cancel holder cleanly and flush all archives to disk
            h.runtime.taskKernel()
                .cancelTask(holderTaskId, "test cleanup");
            h.runtime.sessionManager()
                .endSession("END");
            Assertions.assertTrue(h.diagnostics.flush(3_000L));

            // Verify permitToken is preserved verbatim (never redacted) in Tier-1 world timeline
            // (replayed after mainTaskId archive closed -> routed to world session log).
            List<Path> worldDirs = Stage1IntegrationTestHarness.listSubdirectories(tempDir.resolve("world-sessions"));
            Assertions.assertEquals(1, worldDirs.size());
            List<JsonObject> worldLines = Stage1IntegrationTestHarness.readJsonLines(
                worldDirs.get(0)
                    .resolve("timeline.jsonl"));

            boolean foundPermitTokenVerbatim = false;
            for (JsonObject line : worldLines) {
                if (!line.has("details") || !line.get("details")
                    .isJsonObject()) {
                    continue;
                }
                JsonObject details = line.getAsJsonObject("details");
                if (details.has("permitToken") && consumedPermit.permitToken()
                    .equals(
                        details.get("permitToken")
                            .getAsString())) {
                    foundPermitTokenVerbatim = true;
                }
            }
            Assertions.assertTrue(
                foundPermitTokenVerbatim,
                "Expected verbatim permitToken=" + consumedPermit.permitToken() + " in world timeline.jsonl");

            // Verify task archives on disk (main task SUCCEEDED + contender task G03 RESOURCE_BUSY
            // with verbatim holderTokenId in Tier-2 task timeline and accurate root-cause bucket).
            Path mainArchiveDir = Paths.get(
                h.diagnostics.taskArchiveDirectoryPath(mainTaskId)
                    .orElseThrow(AssertionError::new));
            String mainSummary = Stage1IntegrationTestHarness.readUtf8(mainArchiveDir.resolve("summary.md"));
            Assertions.assertTrue(mainSummary.contains("SUCCEEDED"), "Expected SUCCEEDED in main summary.md");

            Path contenderArchiveDir = Paths.get(
                h.diagnostics.taskArchiveDirectoryPath(contenderTaskId)
                    .orElseThrow(AssertionError::new));
            List<JsonObject> contenderLines = Stage1IntegrationTestHarness
                .readJsonLines(contenderArchiveDir.resolve("timeline.jsonl"));
            boolean foundHolderTokenIdVerbatim = false;
            for (JsonObject line : contenderLines) {
                if (!line.has("details") || !line.get("details")
                    .isJsonObject()) {
                    continue;
                }
                JsonObject details = line.getAsJsonObject("details");
                if (details.has("holderTokenId")) {
                    String tokenVal = details.get("holderTokenId")
                        .getAsString();
                    Assertions.assertFalse(
                        tokenVal.trim()
                            .isEmpty(),
                        "holderTokenId must be non-empty");
                    Assertions.assertFalse(
                        tokenVal.contains("REDACTED"),
                        "holderTokenId must never be redacted: " + tokenVal);
                    Assertions.assertEquals(
                        holderTaskId.value(),
                        details.get("holderTaskId")
                            .getAsString());
                    foundHolderTokenIdVerbatim = true;
                }
            }
            Assertions.assertTrue(
                foundHolderTokenIdVerbatim,
                "Expected verbatim holderTokenId on G03 RESOURCE_BUSY in contender task timeline.jsonl");

            String contenderSummary = Stage1IntegrationTestHarness.readUtf8(contenderArchiveDir.resolve("summary.md"));
            Assertions.assertTrue(contenderSummary.contains("RESOURCE_BUSY"));
            Assertions.assertFalse(
                contenderSummary.contains("[超出白名单边界]"),
                "G03 RESOURCE_BUSY must not be misclassified as [超出白名单边界]");
        }
    }

    @Test
    void interruptedPendingAtomicActionsLeakZeroDiagnosticsBudgetReservations() throws Exception {
        // Tight high-watermark (12) with 4 reserved events per action: leaking even 3 PENDING
        // interruptions without late receipts would permanently exhaust the budget!
        DiagnosticsConfig tightDiagConfig = DiagnosticsConfig.builder(tempDir)
            .queueCapacityEvents(32)
            .highWatermarkEvents(12)
            .lowWatermarkEvents(6)
            .build();
        RuntimeConfig runtimeConfig = new RuntimeConfig(
            RuntimeConfig.DEFAULT_ATOMIC_PERMIT_TTL_NANOS,
            RuntimeConfig.DEFAULT_LEASE_DURATION_TICKS,
            RuntimeConfig.DEFAULT_PROBE_TIMEOUT_NANOS,
            4);

        try (Stage1IntegrationTestHarness h = new Stage1IntegrationTestHarness(
            tempDir,
            tightDiagConfig,
            runtimeConfig,
            null,
            true,
            true)) {

            h.joinWorld(Stage1IntegrationTestHarness.DEFAULT_WORLD, Stage1IntegrationTestHarness.OVERWORLD);
            ResourceKey res = new ResourceKey("container", Stage1IntegrationTestHarness.OVERWORLD, "4,64,4");
            TargetRef target = h.registerAuthorizedTarget(new BlockPos3(4, 64, 4), 1L, res);
            h.motor.immediateAtomicState = ActionOutcomeState.PENDING;

            // Round 1: Emergency stop during PENDING atomic action (no late receipt)
            submitSinglePendingClick(h, "task-pend-1", "act-pend-1", target);
            h.runtime.onClientTick();
            h.runtime.taskKernel()
                .triggerEmergencyStop("estop 1");
            Assertions.assertTrue(h.diagnostics.flush(3_000L));
            h.runtime.taskKernel()
                .resetEmergencyStop("reset 1");
            h.runtime.taskKernel()
                .reconcileAndClearRestriction(res, "cleared 1");

            // Round 2: Explicit cancel during PENDING atomic action (no late receipt)
            submitSinglePendingClick(h, "task-pend-2", "act-pend-2", target);
            h.runtime.onClientTick();
            h.runtime.taskKernel()
                .cancelTask(new TaskId("task-pend-2"), "cancel 2");
            Assertions.assertTrue(h.diagnostics.flush(3_000L));
            h.runtime.taskKernel()
                .reconcileAndClearRestriction(res, "cleared 2");

            // Round 3: Player takeover during PENDING atomic action (no late receipt)
            submitSinglePendingClick(h, "task-pend-3", "act-pend-3", target);
            h.runtime.onClientTick();
            h.runtime.runtimeTaskKernel()
                .triggerPlayerTakeover("takeover 3");
            Assertions.assertTrue(h.diagnostics.flush(3_000L));
            h.runtime.runtimeTaskKernel()
                .clearPlayerTakeover();
            h.runtime.taskKernel()
                .reconcileAndClearRestriction(res, "cleared 3");

            // Round 4: Dimension change during PENDING atomic action (no late receipt)
            submitSinglePendingClick(h, "task-pend-4", "act-pend-4", target);
            h.runtime.onClientTick();
            h.switchDimension(Stage1IntegrationTestHarness.NETHER);
            Assertions.assertTrue(h.diagnostics.flush(3_000L));

            ResourceKey netherRes = new ResourceKey("container", Stage1IntegrationTestHarness.NETHER, "4,64,4");
            TargetRef netherTarget = h.registerAuthorizedTarget(new BlockPos3(4, 64, 4), 1L, netherRes);

            // Round 5: Another emergency stop in Nether (total 5 * 4 = 20 > highWatermarkEvents 12)
            submitSinglePendingClick(h, "task-pend-5", "act-pend-5", netherTarget);
            h.runtime.onClientTick();
            h.runtime.taskKernel()
                .triggerEmergencyStop("estop 5");
            Assertions.assertTrue(h.diagnostics.flush(3_000L));
            h.runtime.taskKernel()
                .resetEmergencyStop("reset 5");
            h.runtime.taskKernel()
                .reconcileAndClearRestriction(netherRes, "cleared 5");

            // Round 6: Normal confirmed action MUST still pass G02 budget reservation and succeed!
            h.motor.immediateAtomicState = ActionOutcomeState.CONFIRMED;
            TaskId finalTask = new TaskId("task-after-5-interrupts");
            submitSinglePendingClick(h, finalTask.value(), "act-final-ok", netherTarget);
            h.runtime.onClientTick();
            h.runtime.onClientTick();

            TaskSnapshot finalSnap = h.runtime.taskKernel()
                .taskSnapshot(finalTask)
                .orElseThrow(AssertionError::new);
            Assertions.assertEquals(
                TaskState.SUCCEEDED,
                finalSnap.state(),
                "After 5 interrupted PENDING actions without late receipts, zero reservation budget must have leaked");
            Assertions.assertEquals(
                0,
                h.runtime.resourceLockManager()
                    .activeLockCount());
        }
    }

    @Test
    void diagnosticsWriteFaultTripsG02CircuitWithoutBlockingEmergencyStopAndRecoversCleanly() throws Exception {
        List<DiagnosticsHealthSnapshot> healthAlerts = new CopyOnWriteArrayList<DiagnosticsHealthSnapshot>();
        DiagnosticsConfig diagConfig = DiagnosticsConfig.builder(tempDir)
            .writeRecoveryCooldownMs(5_000L)
            .build();

        try (Stage1IntegrationTestHarness h = new Stage1IntegrationTestHarness(
            tempDir,
            diagConfig,
            null,
            healthAlerts::add,
            true,
            true)) {

            h.joinWorld(Stage1IntegrationTestHarness.DEFAULT_WORLD, Stage1IntegrationTestHarness.OVERWORLD);
            Assertions.assertTrue(h.diagnostics.flush(3_000L));
            Assertions.assertEquals(
                DiagnosticsHealthState.HEALTHY,
                h.diagnostics.health()
                    .state());

            ResourceKey res = new ResourceKey("block", Stage1IntegrationTestHarness.OVERWORLD, "30,64,30");
            TargetRef target = h.registerAuthorizedTarget(new BlockPos3(30, 64, 30), 1L, res);

            // Start an active continuous ControlLease before disk failure
            TaskId leaseTaskId = new TaskId("task-active-lease");
            AtomicInteger leaseStep = new AtomicInteger(0);
            h.runtime.taskKernel()
                .submitTask(
                    new Stage1IntegrationTestHarness.ScriptedTask(
                        leaseTaskId,
                        Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                        "Active movement lease",
                        Collections.singleton(res),
                        view -> leaseStep.getAndIncrement() == 0
                            ? Optional.of(
                                Stage1IntegrationTestHarness.request(
                                    "act-lease-1",
                                    leaseTaskId,
                                    view.generation(),
                                    "s-move",
                                    Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                                    ActionKind.MOVE_TO_TARGET,
                                    target,
                                    AccessCapability.VIEW,
                                    EvidenceRequirement.NONE,
                                    Collections.singletonMap("maxDurationTicks", "20")))
                            : Optional.<com.gtnhflow.api.publicapi.action.ActionRequest>empty()));
            h.runtime.onClientTick();
            Assertions.assertEquals(1, h.motor.startedLeases.size());
            Assertions.assertEquals(
                1,
                h.runtime.resourceLockManager()
                    .activeLockCount());
            Assertions.assertTrue(h.diagnostics.flush(3_000L));

            // Inject disk write failure and trigger a write so the circuit trips to WRITE_FAILED
            h.fileSystem.setFailWrites(true);
            TaskId probeFaultTaskId = new TaskId("task-triggers-fault");
            ResourceKey res2 = new ResourceKey("container", Stage1IntegrationTestHarness.OVERWORLD, "35,64,35");
            TargetRef target2 = h.registerAuthorizedTarget(new BlockPos3(35, 64, 35), 1L, res2);
            submitSinglePendingClick(h, probeFaultTaskId.value(), "act-trip-fault", target2);
            h.runtime.onClientTick();
            Assertions.assertTrue(h.diagnostics.flush(3_000L));

            Assertions.assertEquals(
                DiagnosticsHealthState.WRITE_FAILED,
                h.diagnostics.health()
                    .state());
            Assertions.assertFalse(
                h.diagnostics.health()
                    .canAcceptNewActions());
            Assertions.assertFalse(healthAlerts.isEmpty(), "Independent diagnostics health alert must fire");

            // While WRITE_FAILED, new task MUST be rejected at G02 (DIAGNOSTICS_DEGRADED) with zero new motor calls
            int executedBefore = h.motor.executedPermits.size();
            TaskId blockedTaskId = new TaskId("task-blocked-by-fault");
            submitSinglePendingClick(h, blockedTaskId.value(), "act-blocked-by-fault", target2);
            h.runtime.onClientTick();
            h.runtime.onClientTick();

            TaskSnapshot blockedSnap = h.runtime.taskKernel()
                .taskSnapshot(blockedTaskId)
                .orElseThrow(AssertionError::new);
            Assertions.assertEquals(TaskState.FAILED, blockedSnap.state());
            Assertions.assertEquals(
                "DIAGNOSTICS_DEGRADED",
                blockedSnap.terminalReasonCode()
                    .orElse(""));
            Assertions.assertEquals(
                executedBefore,
                h.motor.executedPermits.size(),
                "G02 must prevent motor dispatch while diagnostics circuit is tripped");

            // Emergency stop MUST still succeed immediately while disk is failed, releasing lease inputs & locks!
            int releaseCountBefore = h.motor.releasedInputReasons.size();
            long estopStartNanos = System.nanoTime();
            h.runtime.taskKernel()
                .triggerEmergencyStop("disk fault emergency stop");
            long estopElapsedMs = (System.nanoTime() - estopStartNanos) / 1_000_000L;

            Assertions.assertTrue(estopElapsedMs < 200L, "Emergency stop must not block on disk fault");
            Assertions.assertTrue(
                h.runtime.taskKernel()
                    .isEmergencyStopped());
            Assertions.assertTrue(
                h.motor.releasedInputReasons.size() > releaseCountBefore,
                "Emergency stop must release simulated inputs even when diagnostics disk has failed");
            Assertions.assertEquals(
                0,
                h.runtime.resourceLockManager()
                    .activeLockCount());

            // Restore disk writability, trigger recovery probe, reset emergency stop, and verify clean recovery
            h.fileSystem.setFailWrites(false);
            h.diagnostics.requestRecoveryProbe();
            Assertions.assertTrue(h.diagnostics.flush(3_000L));
            Assertions.assertEquals(
                DiagnosticsHealthState.HEALTHY,
                h.diagnostics.health()
                    .state());

            h.runtime.taskKernel()
                .resetEmergencyStop("disk recovered");
            TaskId recoveredTaskId = new TaskId("task-after-recovery");
            submitSinglePendingClick(h, recoveredTaskId.value(), "act-recovered", target2);
            h.runtime.onClientTick();
            h.runtime.onClientTick();

            TaskSnapshot recoveredSnap = h.runtime.taskKernel()
                .taskSnapshot(recoveredTaskId)
                .orElseThrow(AssertionError::new);
            Assertions.assertEquals(TaskState.SUCCEEDED, recoveredSnap.state());

            // Verify world timeline explicitly recorded gap reconciliation with autoResumeOldTasks=false
            Assertions.assertTrue(h.diagnostics.flush(3_000L));
            Path worldTimeline = Paths.get(
                h.diagnostics.activeLogDirectoryPath()
                    .orElseThrow(AssertionError::new))
                .resolve("timeline.jsonl");
            List<JsonObject> records = Stage1IntegrationTestHarness.readJsonLines(worldTimeline);
            boolean foundGapReconciled = false;
            for (JsonObject record : records) {
                if ("DIAGNOSTICS_GAP_RECONCILED".equals(
                    record.get("reasonCode")
                        .getAsString())) {
                    foundGapReconciled = true;
                    JsonObject details = record.getAsJsonObject("details");
                    Assertions.assertEquals(
                        "false",
                        details.get("autoResumeOldTasks")
                            .getAsString());
                }
            }
            Assertions.assertTrue(foundGapReconciled, "Recovery must explicitly record DIAGNOSTICS_GAP_RECONCILED");
        }
    }

    private static void submitSinglePendingClick(Stage1IntegrationTestHarness h, String taskId, String actionId,
        TargetRef target) {
        TaskId tid = new TaskId(taskId);
        AtomicInteger sent = new AtomicInteger(0);
        h.runtime.taskKernel()
            .submitTask(
                new Stage1IntegrationTestHarness.ScriptedTask(
                    tid,
                    Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                    "Click task " + taskId,
                    Collections.singleton(target.resourceKey()),
                    view -> sent.getAndIncrement() == 0 ? Optional.of(
                        Stage1IntegrationTestHarness.request(
                            actionId,
                            tid,
                            view.generation(),
                            "step-click",
                            Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                            ActionKind.CONTAINER_CLICK,
                            target,
                            AccessCapability.EXTRACT,
                            EvidenceRequirement.NONE,
                            null))
                        : Optional.<com.gtnhflow.api.publicapi.action.ActionRequest>empty()));
    }
}
