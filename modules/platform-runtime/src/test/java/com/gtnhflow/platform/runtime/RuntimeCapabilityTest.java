package com.gtnhflow.platform.runtime;

import static com.gtnhflow.platform.runtime.RuntimeTestHarness.OVERWORLD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.FutureTask;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.TelemetryPacketHook;
import com.gtnhflow.api.internal.probe.ActiveProbePort;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsReporter;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateCheckContext;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.service.SessionLifecycleListener;
import com.gtnhflow.api.publicapi.task.FlowPlugin;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.api.publicapi.task.WithdrawalService;

final class RuntimeCapabilityTest {

    private final RuntimeTestHarness h = new RuntimeTestHarness();
    private final FlowPluginContext plugin = h.registerSimplePlugin("local").capturedContext;
    private final TaskId id = new TaskId("owner");
    private final TargetRef target = h.registerTarget(new BlockPos3(1, 64, 2), 1L,
        new ResourceKey("block", OVERWORLD, "target"));

    private ActionRequest open() {
        return RuntimeTestHarness.atomicRequest("open", id, TaskGeneration.INITIAL, "s", "local",
            ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN, null, null, null, null, 0L);
    }

    private void assertReadOnly(WorldPerception view) {
        assertNotSame(h.perception, view);
        assertFalse(view instanceof ActiveProbePort);
        assertFalse(view instanceof TelemetryPacketHook);
        assertFalse(view instanceof SessionLifecycleListener);
        assertEquals(target, view.resolveTarget(OVERWORLD, target.position(), null).get());
    }

    @Test
    void taskAndRuleQueriesExpireOnReturnIncludingPreview() {
        assertReadOnly(h.runtime.readOnlyPerception());
        assertNotSame(h.runtime.readOnlyPerception(), plugin.worldPerception());
        assertReadOnly(plugin.worldPerception());
        List<WorldPerception> seen = new ArrayList<>();
        GateCheck rule = new GateCheck() {
            public String pluginId() { return "local"; }
            public String ruleId() { return "read"; }
            public GateDecision evaluate(GateCheckContext context) {
                assertReadOnly(context.perception());
                seen.add(context.perception());
                return GateDecision.allow(GateId.G05, Collections.emptyList());
            }
        };
        List<GateCheck> checks = Collections.singletonList(rule);
        assertTrue(plugin.taskKernel().previewGates(open(), checks).isAllowed());
        assertThrows(IllegalStateException.class, seen.get(0)::playerPosition);
        plugin.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(id, "local", null, checks, view -> {
            assertReadOnly(view.perception());
            seen.add(view.perception());
            return Optional.of(open());
        }));
        h.runtime.onClientTick();
        assertEquals(3, seen.size());
        for (WorldPerception view : seen) {
            assertThrows(IllegalStateException.class, view::currentSessionId);
        }
        assertEquals(1, h.motor.executedPermits.size());
        assertReadOnly(plugin.worldPerception());
    }

    @Test
    void oldQueryReporterAndPreviewCannotFollowSameIdReload() {
        WorldPerception previous = plugin.worldPerception();
        WithdrawalService withdrawals = plugin.withdrawals();
        StorageWithdrawalRequest take =
            new StorageWithdrawalRequest(target,
                new SnapshotStamp(target.sessionId(), OVERWORLD,
                    TelemetrySource.CLIENT_WORLD, 1, 1, 1),
                new ItemKey("test:item", 0), 1);
        DiagnosticsReporter reporter = plugin.diagnosticsSink();
        assertFalse(reporter instanceof DiagnosticsSink);
        assertFalse(reporter instanceof AutoCloseable);
        h.runtime.pluginLifecycleHost().unregisterPlugin("local");
        FlowPluginContext current = h.registerSimplePlugin("local").capturedContext;
        assertReadOnly(current.worldPerception());
        assertThrows(IllegalStateException.class, previous::currentSessionId);
        assertThrows(IllegalStateException.class, () -> withdrawals.take(id, take));
        assertThrows(IllegalStateException.class, () -> reporter.record(event().build()));
        assertThrows(IllegalStateException.class, () -> plugin.taskKernel().previewGates(open(), null));
        assertTrue(h.motor.executedPermits.isEmpty());
    }

    @Test
    void failedActivationRevokesAlreadyDeliveredCapabilities() {
        List<FlowPluginContext> captured = new ArrayList<>();
        FlowPlugin broken = new FlowPlugin() {
            public String pluginId() { return "broken"; }
            public String displayNameKey() { return "broken"; }
            public void onEnable(FlowPluginContext context) {
                captured.add(context);
                throw new NoClassDefFoundError("missing optional type");
            }
            public void onDisable() {}
        };
        assertThrows(NoClassDefFoundError.class, () -> h.runtime.pluginLifecycleHost().registerPlugin(broken));
        assertFalse(h.runtime.pluginLifecycleHost().registeredPluginIds().contains("broken"));
        FlowPluginContext old = captured.get(0);
        assertThrows(IllegalStateException.class, old.worldPerception()::playerPosition);
        assertThrows(IllegalStateException.class, () -> old.diagnosticsSink().record(event().build()));
    }

    private DiagnosticsEvent.Builder event() {
        return DiagnosticsEvent.builder("foreign-id", "platform-runtime", DiagCategory.UI_ACTION, DiagSeverity.INFO)
            .reasonCode("selected").details(Collections.singletonMap("pluginId", "foreign"));
    }

    @Test
    void reporterBindsTrustedIdentityAndDoesNotSpendAnotherTasksBudget() {
        h.motor.immediateAtomicState = ActionOutcomeState.PENDING;
        plugin.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(id, "local", null, null,
            view -> Optional.of(open())));
        h.runtime.onClientTick();
        FlowPluginContext other = h.registerSimplePlugin("other").capturedContext;
        assertFalse(other.taskKernel().taskSnapshot(id).isPresent());
        assertTrue(other.taskKernel().activeTasks().isEmpty());
        assertThrows(SecurityException.class, () -> other.diagnosticsSink().record(event().taskId(id).build()));
        assertThrows(SecurityException.class, () -> plugin.diagnosticsSink().record(event()
            .taskId(id).taskGeneration(TaskGeneration.INITIAL.next()).build()));
        assertThrows(SecurityException.class, () -> plugin.diagnosticsSink().record(event()
            .actionId(open().actionId()).build()));
        assertThrows(SecurityException.class, () -> plugin.diagnosticsSink().record(DiagnosticsEvent
            .builder("denial", "platform-runtime", DiagCategory.GATE_REJECT, DiagSeverity.WARN).build()));
        assertTrue(h.diagnostics.activeReservations.contains(open().actionId()));
        plugin.diagnosticsSink().record(event().taskId(id).build());
        DiagnosticsEvent stored = h.diagnostics.events.get(h.diagnostics.events.size() - 1);
        assertEquals("plugin.local", stored.moduleName());
        assertEquals("local", stored.details().get("pluginId"));
        assertNotEquals("foreign-id", stored.eventId());
        assertEquals(id, stored.taskId().get());
        assertEquals(h.activeSession, stored.sessionId().get());
        assertEquals(TaskGeneration.INITIAL, stored.taskGeneration().get());
    }

    @Test
    void workerStopLatchesBeforeG07AndOnlyClientThreadReleasesInputs() throws Exception {
        TaskKernel kernel = plugin.taskKernel();
        kernel.submitTask(new RuntimeTestHarness.ScriptedTask(id, "local", null, null, view -> Optional.of(open())));
        FutureTask<Void> worker = new FutureTask<>(() -> {
            assertThrows(IllegalStateException.class, () -> kernel.cancelTask(id, "off-thread"));
            assertThrows(IllegalStateException.class, () -> kernel.previewGates(open(), null));
            assertThrows(IllegalStateException.class, plugin.worldPerception()::playerPosition);
            kernel.triggerEmergencyStop("stop");
            return null;
        });
        h.motor.onPrecheckHook = () -> {
            new Thread(worker, "test-stop").start();
            try {
                worker.get();
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
            assertTrue(kernel.isEmergencyStopped());
            assertTrue(h.motor.releasedInputReasons.isEmpty());
            assertFalse(h.runtime.taskKernel().resetEmergencyStop("before cleanup"));
        };
        h.runtime.onClientTick();
        assertTrue(worker.isDone());
        worker.get();
        assertEquals(GateId.G07, h.runtime.runtimeTaskKernel().lastGateDecision(id).get().decidedAtGate());
        assertTrue(h.motor.executedPermits.isEmpty());
        h.runtime.onClientTick(false);
        assertEquals(1, h.motor.releasedInputReasons.size());
        assertEquals(TaskState.CANCELLED, kernel.taskSnapshot(id).get().state());
        assertTrue(h.runtime.taskKernel().resetEmergencyStop("reviewed"));
        assertTrue(h.diagnostics.events.stream().anyMatch(e -> "CLIENT_THREAD_REQUIRED".equals(e.reasonCode())));
    }

    @Test
    void sessionFailuresAreReportedAndDoNotSkipLaterCleanupEvenIfLoggingFails() {
        SessionManager sessions = h.runtime.sessionManager();
        List<SessionId> cleaned = new ArrayList<>();
        sessions.addListener(new SessionLifecycleListener() {
            public void onSessionStarted(SessionId session, DimensionId dimension, long time) {
                throw new IllegalArgumentException("test");
            }

            public void onSessionInvalidated(SessionId session, String reason, long time) {
                throw new IllegalStateException("test", new IllegalArgumentException("cause"));
            }
        });
        sessions.addListener(new SessionLifecycleListener() {
            public void onSessionStarted(SessionId session, DimensionId dimension, long time) {}
            public void onSessionInvalidated(SessionId session, String reason, long time) { cleaned.add(session); }
        });
        SessionId original = h.activeSession;
        SessionId replacement = h.switchDimension(new DimensionId(2));
        assertEquals(Collections.singletonList(original), cleaned);
        DiagnosticsEvent error = h.diagnostics.events.stream()
            .filter(event -> "SESSION_END_LISTENER_FAILED".equals(event.reasonCode())).findFirst().get();
        assertEquals(original, error.sessionId().get());
        assertTrue(error.details().get("stackTrace").contains("Caused by java.lang.IllegalArgumentException"));
        assertEquals(Thread.currentThread().getName(), error.details().get("thread"));
        h.diagnostics.throwOnRecord = true;
        sessions.endSession("end");
        assertEquals(replacement, cleaned.get(1));
        assertFalse(sessions.currentSessionId().isPresent());
        assertFalse(sessions.currentWorldKey().isPresent());
        assertTrue(sessions.lastLifecycleFailure().get().contains("DIAGNOSTICS_UNAVAILABLE"));
    }

    @Test
    void linkageFailureInG05RevokesTheViewAndReleasesTheWholeGroup() {
        List<WorldPerception> captured = new ArrayList<>();
        GateCheck failing = new GateCheck() {
            public String pluginId() { return "local"; }
            public String ruleId() { return "missing"; }
            public GateDecision evaluate(GateCheckContext context) {
                captured.add(context.perception());
                throw new NoClassDefFoundError("unavailable");
            }
        };
        plugin.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(id, "local", null,
            Collections.singletonList(failing), view -> Optional.of(open())));
        h.runtime.onClientTick();
        assertEquals(GateId.G05, h.runtime.runtimeTaskKernel().lastGateDecision(id).get().decidedAtGate());
        assertEquals(1, h.diagnostics.gateRejectEvents().size());
        assertTrue(h.diagnostics.activeReservations.isEmpty());
        assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        assertThrows(IllegalStateException.class, captured.get(0)::currentDimensionId);
        assertTrue(h.motor.executedPermits.isEmpty());
    }

    @Test
    void playerPauseBetweenG06AndG07SurvivesReleaseAndCannotBeResumedByAPlugin() {
        TaskKernel kernel = plugin.taskKernel();
        kernel.submitTask(new RuntimeTestHarness.ScriptedTask(id, "local", null, null, view ->
            Optional.of(RuntimeTestHarness.atomicRequest("open-" + view.generation().value(), id,
                view.generation(), "s", "local", ActionKind.OPEN_CONTAINER, target, AccessCapability.OPEN,
                null, null, null, null, 0L))));
        h.motor.onPrecheckHook = h.runtime.runtimeTaskKernel()::pauseAllByPlayer;
        h.runtime.onClientTick();
        assertEquals(GateId.G07, h.runtime.runtimeTaskKernel().lastGateDecision(id).get().decidedAtGate());
        assertTrue(h.motor.executedPermits.isEmpty());
        assertTrue(h.diagnostics.activeReservations.isEmpty());
        assertEquals(0, h.runtime.resourceLockManager().activeLockCount());
        h.runtime.runtimeTaskKernel().pauseAllByPlayer();
        kernel.resumeTask(id);
        h.runtime.onClientTick();
        assertEquals(TaskState.PAUSED, kernel.taskSnapshot(id).get().state());
        assertTrue(h.motor.executedPermits.isEmpty());
        h.runtime.taskKernel().resumeTask(id);
        h.runtime.onClientTick();
        assertEquals(TaskGeneration.INITIAL.next(), h.motor.executedPermits.get(0).generation());
    }

    @Test
    void manualResumeUsesConfirmedProgressAndDoesNotRepeatTheFirstStep() {
        List<String> history = new ArrayList<>();
        plugin.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(id, "local", null, null, view -> {
            if (!view.lastOutcome().isPresent()) {
                history.add("first");
                return Optional.of(open());
            }
            assertEquals(ActionOutcomeState.CONFIRMED, view.lastOutcome().get().state());
            history.add(view.lastOutcome().get().actionId().value());
            return Optional.empty();
        }));
        h.runtime.onClientTick();
        assertEquals(1, h.motor.executedPermits.size());
        h.runtime.runtimeTaskKernel().pauseAllByPlayer();
        h.runtime.onClientTick(false);
        h.runtime.onClientTick(true);
        assertEquals(Collections.singletonList("first"), history);
        h.runtime.taskKernel().resumeTask(id);
        h.runtime.onClientTick();
        assertEquals(2, history.size());
        assertEquals("open", history.get(1));
        assertEquals(1, h.motor.executedPermits.size());
        assertEquals(TaskState.SUCCEEDED, plugin.taskKernel().taskSnapshot(id).get().state());
    }
}
