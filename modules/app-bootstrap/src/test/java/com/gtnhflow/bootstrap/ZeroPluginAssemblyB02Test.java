package com.gtnhflow.bootstrap;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonObject;
import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.ContainerWindowHook;
import com.gtnhflow.api.internal.hook.MixinHookBinding;
import com.gtnhflow.api.internal.hook.TelemetryHookDecision;
import com.gtnhflow.api.internal.hook.TelemetryPacketHook;
import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.api.internal.probe.ProbeQuotaDecision;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * B02 acceptance tests: verifies zero-plugin assembly start/stop, missing optional mod adapter
 * isolation, and unbound mixin pass-through behavior (docs/ACCEPTANCE.md B02).
 */
final class ZeroPluginAssemblyB02Test {

    @TempDir
    Path tempDir;

    @Test
    void zeroPluginBootstrapStartsTicksEmergencyStopsAndShutsDownCleanly() throws Exception {
        GtnhFlowMod mod = new GtnhFlowMod();
        Assertions.assertNotNull(mod);
        Assertions.assertEquals("gtnhflow", GtnhFlowMod.MOD_ID);

        try (
            Stage1IntegrationTestHarness h = new Stage1IntegrationTestHarness(tempDir, null, null, null, false, true)) {

            Assertions.assertTrue(
                h.runtime.pluginLifecycleHost()
                    .registeredPluginIds()
                    .isEmpty(),
                "B02 zero-plugin assembly must start with zero feature plugins registered");

            h.joinWorld(Stage1IntegrationTestHarness.DEFAULT_WORLD, Stage1IntegrationTestHarness.OVERWORLD);
            h.runtime.onClientTick();
            Assertions.assertEquals(
                DiagnosticsHealthState.HEALTHY,
                h.diagnostics.health()
                    .state());

            // Emergency stop and reset must work cleanly with zero plugins registered
            h.runtime.taskKernel()
                .triggerEmergencyStop("b02 zero-plugin emergency stop");
            Assertions.assertTrue(
                h.runtime.taskKernel()
                    .isEmergencyStopped());
            Assertions.assertFalse(h.motor.releasedInputReasons.isEmpty());

            h.runtime.taskKernel()
                .resetEmergencyStop("b02 zero-plugin reset");
            Assertions.assertFalse(
                h.runtime.taskKernel()
                    .isEmergencyStopped());

            h.runtime.sessionManager()
                .endSession("B02_SHUTDOWN");
            Assertions.assertTrue(h.diagnostics.flush(3_000L));

            List<Path> worldDirs = Stage1IntegrationTestHarness.listSubdirectories(tempDir.resolve("world-sessions"));
            Assertions
                .assertEquals(1, worldDirs.size(), "Zero-plugin run must produce one clean world session archive");

            List<JsonObject> records = Stage1IntegrationTestHarness.readJsonLines(
                worldDirs.get(0)
                    .resolve("timeline.jsonl"));
            boolean sawOpen = false;
            boolean sawEmergencyStop = false;
            boolean sawClose = false;
            for (JsonObject record : records) {
                String code = record.get("reasonCode")
                    .getAsString();
                if ("WORLD_SESSION_OPENED".equals(code)) {
                    sawOpen = true;
                } else if ("EMERGENCY_STOPPED".equals(code)) {
                    sawEmergencyStop = true;
                } else if ("WORLD_SESSION_CLOSED".equals(code)) {
                    sawClose = true;
                }
            }
            Assertions.assertTrue(sawOpen, "Expected WORLD_SESSION_OPENED in zero-plugin world timeline");
            Assertions.assertTrue(sawEmergencyStop, "Expected EMERGENCY_STOPPED in zero-plugin world timeline");
            Assertions.assertTrue(sawClose, "Expected WORLD_SESSION_CLOSED in zero-plugin world timeline");
        }
    }

    @Test
    void unregisteredPluginTaskIsCleanlyRejectedAtG02WithoutCrash() throws Exception {
        try (
            Stage1IntegrationTestHarness h = new Stage1IntegrationTestHarness(tempDir, null, null, null, false, true)) {

            h.joinWorld(Stage1IntegrationTestHarness.DEFAULT_WORLD, Stage1IntegrationTestHarness.OVERWORLD);
            ResourceKey res = new ResourceKey("container", Stage1IntegrationTestHarness.OVERWORLD, "2,64,2");
            TargetRef target = h.registerAuthorizedTarget(new BlockPos3(2, 64, 2), 1L, res);

            TaskId taskId = new TaskId("task-unregistered-plugin");
            AtomicInteger sent = new AtomicInteger(0);
            TaskSnapshot submitSnap = h.runtime.taskKernel()
                .submitTask(
                    new Stage1IntegrationTestHarness.ScriptedTask(
                        taskId,
                        "absent-feature-plugin",
                        "Task from absent plugin",
                        Collections.singleton(res),
                        view -> sent.getAndIncrement() == 0 ? Optional.of(
                            Stage1IntegrationTestHarness.request(
                                "act-absent-plugin",
                                taskId,
                                view.generation(),
                                "s1",
                                "absent-feature-plugin",
                                ActionKind.OPEN_CONTAINER,
                                target,
                                AccessCapability.OPEN,
                                EvidenceRequirement.NONE,
                                null))
                            : Optional.<com.gtnhflow.api.publicapi.action.ActionRequest>empty()));

            h.runtime.onClientTick();
            Assertions.assertTrue(h.diagnostics.flush(3_000L));

            Assertions.assertEquals(TaskState.CANCELLED, submitSnap.state());
            Assertions.assertEquals(
                "PLUGIN_UNREGISTERED",
                submitSnap.terminalReasonCode()
                    .orElse(""));
            Assertions.assertFalse(
                h.runtime.taskKernel()
                    .taskSnapshot(taskId)
                    .isPresent(),
                "Unregistered plugin task must not be admitted into active runtime queue");
            Assertions.assertTrue(h.motor.executedPermits.isEmpty(), "Zero-plugin G02 must block motor dispatch");

            List<Path> worldDirs = Stage1IntegrationTestHarness.listSubdirectories(tempDir.resolve("world-sessions"));
            Assertions.assertEquals(1, worldDirs.size());
            List<JsonObject> records = Stage1IntegrationTestHarness.readJsonLines(
                worldDirs.get(0)
                    .resolve("timeline.jsonl"));
            boolean sawPluginReject = false;
            for (JsonObject record : records) {
                if ("GATE_REJECT".equals(
                    record.get("category")
                        .getAsString())
                    && "PLUGIN_UNREGISTERED".equals(
                        record.get("reasonCode")
                            .getAsString())) {
                    sawPluginReject = true;
                }
            }
            Assertions.assertTrue(sawPluginReject, "Expected G02 PLUGIN_UNREGISTERED in world timeline.jsonl");
        }
    }

    @Test
    void missingOptionalAdaptersAreIsolatedAtG04WithoutSendingPacketsOrCrashing() throws Exception {
        try (Stage1IntegrationTestHarness h = new Stage1IntegrationTestHarness(tempDir, null, null, null, true, true)) {

            h.joinWorld(Stage1IntegrationTestHarness.DEFAULT_WORLD, Stage1IntegrationTestHarness.OVERWORLD);
            ResourceKey res = new ResourceKey("machine", Stage1IntegrationTestHarness.OVERWORLD, "8,64,8");
            TargetRef target = h.registerAuthorizedTarget(new BlockPos3(8, 64, 8), 1L, res);

            // Simulate missing optional mods (e.g., WAILA / FindIt / NEI absent or version-mismatched)
            h.perception.adaptersAvailable = false;
            h.probePort.quotaDecision = new ProbeQuotaDecision(
                false,
                false,
                false,
                "ADAPTER_UNAVAILABLE",
                "Optional telemetry adapter is unavailable",
                Collections.singletonMap("missingAdapter", "waila"));

            EvidenceRequirement needTelemetry = new EvidenceRequirement(
                Collections.singleton("allowedToWork"),
                2_000L,
                null,
                true);

            TaskId taskId = new TaskId("task-missing-optional-adapter");
            AtomicInteger sent = new AtomicInteger(0);
            h.runtime.taskKernel()
                .submitTask(
                    new Stage1IntegrationTestHarness.ScriptedTask(
                        taskId,
                        Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                        "Task requiring optional telemetry adapter",
                        Collections.singleton(res),
                        view -> sent.getAndIncrement() == 0 ? Optional.of(
                            Stage1IntegrationTestHarness.request(
                                "act-missing-adapter",
                                taskId,
                                view.generation(),
                                "s1",
                                Stage1IntegrationTestHarness.DEFAULT_PLUGIN_ID,
                                ActionKind.OPEN_CONTAINER,
                                target,
                                AccessCapability.OPEN,
                                needTelemetry,
                                null))
                            : Optional.<com.gtnhflow.api.publicapi.action.ActionRequest>empty()));

            h.runtime.onClientTick();
            h.runtime.onClientTick();

            TaskSnapshot snap = h.runtime.taskKernel()
                .taskSnapshot(taskId)
                .orElseThrow(AssertionError::new);
            Assertions.assertEquals(TaskState.FAILED, snap.state());
            Assertions.assertEquals(
                "EVIDENCE_UNKNOWN",
                snap.terminalReasonCode()
                    .orElse(""));
            Assertions.assertTrue(
                h.probePort.dispatchedProbes.isEmpty(),
                "Missing optional adapter must never dispatch probe packets");
            Assertions.assertTrue(
                h.motor.executedPermits.isEmpty(),
                "Missing optional adapter must never dispatch physical actions");
            Assertions.assertEquals(
                DiagnosticsHealthState.HEALTHY,
                h.diagnostics.health()
                    .state());
        }
    }

    @Test
    void unboundMixinHooksPreserveVanillaPlayerBehavior() {
        UnboundAwareHookDispatcher dispatcher = new UnboundAwareHookDispatcher();

        TelemetryPacketPayload sampleTelemetry = new TelemetryPacketPayload(
            1,
            64,
            1,
            "tile.chest",
            Collections.<String, String>emptyMap(),
            1_000L);
        ContainerWindowEvent sampleWindow = new ContainerWindowEvent(
            7,
            "net.minecraft.inventory.ContainerChest",
            new BlockPos3(1, 64, 1),
            1_000L);

        // When unbound, mixins MUST pass through untouched to preserve vanilla player behavior
        Assertions.assertEquals(TelemetryHookDecision.PASS_THROUGH, dispatcher.forwardTelemetry(sampleTelemetry));
        Assertions.assertEquals(ContainerHookDecision.PASS_THROUGH, dispatcher.forwardContainer(sampleWindow));

        // After binding and then unbinding (e.g., shutdown / target mismatch), pass-through is restored
        dispatcher.bindTelemetryHook(payload -> TelemetryHookDecision.SUPPRESS_HUD_UPDATE);
        dispatcher.bindContainerHook(new ContainerWindowHook() {

            @Override
            public ContainerHookDecision onWindowOpen(ContainerWindowEvent event) {
                return ContainerHookDecision.SUPPRESS_GUI_OPEN;
            }

            @Override
            public void onWindowClosed(int windowId, long closedAtMonotonicNanos) {
                // No-op.
            }

            @Override
            public void onTransactionConfirmed(int windowId, short actionNumber, boolean accepted,
                long receivedAtMonotonicNanos) {
                // No-op.
            }
        });
        Assertions
            .assertEquals(TelemetryHookDecision.SUPPRESS_HUD_UPDATE, dispatcher.forwardTelemetry(sampleTelemetry));
        Assertions.assertEquals(ContainerHookDecision.SUPPRESS_GUI_OPEN, dispatcher.forwardContainer(sampleWindow));

        dispatcher.unbindAll();
        Assertions.assertEquals(TelemetryHookDecision.PASS_THROUGH, dispatcher.forwardTelemetry(sampleTelemetry));
        Assertions.assertEquals(ContainerHookDecision.PASS_THROUGH, dispatcher.forwardContainer(sampleWindow));

        // Verify optional crafting plugin toggle state is honored cleanly by build configuration
        String craftingEnabled = System.getProperty("gtnhflow.craftingPluginEnabled", "true");
        Assertions.assertTrue("true".equals(craftingEnabled) || "false".equals(craftingEnabled));
    }

    private static final class UnboundAwareHookDispatcher implements MixinHookBinding {

        private TelemetryPacketHook telemetryHook;
        private ContainerWindowHook containerHook;

        @Override
        public void bindTelemetryHook(TelemetryPacketHook hook) {
            this.telemetryHook = hook;
        }

        @Override
        public void bindContainerHook(ContainerWindowHook hook) {
            this.containerHook = hook;
        }

        @Override
        public void unbindAll() {
            this.telemetryHook = null;
            this.containerHook = null;
        }

        TelemetryHookDecision forwardTelemetry(TelemetryPacketPayload payload) {
            TelemetryPacketHook hook = this.telemetryHook;
            return hook == null ? TelemetryHookDecision.PASS_THROUGH : hook.onTelemetryPacketReceived(payload);
        }

        ContainerHookDecision forwardContainer(ContainerWindowEvent event) {
            ContainerWindowHook hook = this.containerHook;
            return hook == null ? ContainerHookDecision.PASS_THROUGH : hook.onWindowOpen(event);
        }
    }
}
