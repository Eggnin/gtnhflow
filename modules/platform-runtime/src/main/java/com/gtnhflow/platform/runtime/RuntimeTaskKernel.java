package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import com.gtnhflow.api.internal.motor.ControlLeaseReport;
import com.gtnhflow.api.internal.motor.ControlLeaseState;
import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.internal.motor.MotorReportListener;
import com.gtnhflow.api.internal.motor.MotorService;
import com.gtnhflow.api.internal.motor.MotorTaskRevocation;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.AtomicResourceScope;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.probe.ActiveProbePort;
import com.gtnhflow.api.internal.probe.ProbeCompletionEvent;
import com.gtnhflow.api.internal.probe.ProbeCompletionListener;
import com.gtnhflow.api.internal.probe.ProbeCompletionState;
import com.gtnhflow.api.internal.probe.ProbeDispatchResult;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.action.ExecutionMode;
import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateDecisionStatus;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.gate.GateReason;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SpatialAccessDecision;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.perception.VerifiedWindow;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.FlowTask;
import com.gtnhflow.api.publicapi.task.TaskExecutionView;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Core task runtime kernel implementing {@link TaskKernel}, {@link MotorReportListener}, and
 * {@link ProbeCompletionListener} (ARCHITECTURE_RULES.md §5-§6, specs/platform-core.md §1-§4).
 *
 * <p>Manages task lifecycle states, generations, unified G01-G07 dispatch, G04 single bounded
 * auto-refresh probe derivation and single wakeup, player pause and system emergency stop / reset,
 * session invalidation, and precise {@link ResourceKey}-scoped unresolved restrictions.
 */
public final class RuntimeTaskKernel implements TaskKernel, MotorReportListener, ProbeCompletionListener {

    /**
     * Read-only lookup for verifying plugin registration status.
     */
    public interface PluginRegistrationLookup {

        boolean isPluginRegistered(String pluginId);
    }

    private final RuntimeClock clock;
    private final RuntimeIdGenerator idGenerator;
    private final RuntimeConfig config;
    private final SessionManager sessionManager;
    private final WorldPerception perception;
    private final MotorService motorService;
    private final ActiveProbePort activeProbePort;
    private final DiagnosticsSink diagnosticsSink;
    private final ResourceLockManager lockManager;
    private final UnresolvedRestrictionRegistry restrictionRegistry;
    private final RuntimePermitIssuer permitIssuer;
    private final GatePipeline gatePipeline;
    private PluginRegistrationLookup pluginLookup;

    private final Map<TaskId, ManagedTask> tasks = new LinkedHashMap<TaskId, ManagedTask>();
    // History retains only immutable results, never the task implementation or its plugin.
    private final Map<TaskId, TaskSnapshot> terminalTasks = new LinkedHashMap<>();
    private final Map<TaskId, GateDecision> terminalDecisions = new LinkedHashMap<>();
    private final Map<ActionId, PendingAtomicAttempt> pendingAtomics =
        new LinkedHashMap<ActionId, PendingAtomicAttempt>();
    private final Set<ActionId> settledActionIds = new LinkedHashSet<ActionId>();
    private final Map<String, ActiveLeaseAttempt> activeLeases =
        new LinkedHashMap<String, ActiveLeaseAttempt>();
    private final Map<ActionId, PendingProbeAttempt> pendingProbes =
        new LinkedHashMap<ActionId, PendingProbeAttempt>();
    private final Map<TaskId, PassiveWaitAttempt> pendingPassiveWaits =
        new LinkedHashMap<TaskId, PassiveWaitAttempt>();

    private final Thread clientThread = Thread.currentThread();
    private final AtomicBoolean stopRequested = new AtomicBoolean();
    private final AtomicInteger offThreadCalls = new AtomicInteger();
    private volatile boolean emergencyStopped;
    private boolean pausingAll;
    private boolean dispatchAllowed = true;

    private final GatePipeline.RuntimeGateContext gateContext = new KernelGateContext();

    public RuntimeTaskKernel(
        RuntimeClock clock,
        RuntimeIdGenerator idGenerator,
        RuntimeConfig config,
        SessionManager sessionManager,
        WorldPerception perception,
        MotorService motorService,
        ActiveProbePort activeProbePort,
        DiagnosticsSink diagnosticsSink,
        ResourceLockManager lockManager,
        UnresolvedRestrictionRegistry restrictionRegistry,
        RuntimePermitIssuer permitIssuer,
        GatePipeline gatePipeline) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.config = Objects.requireNonNull(config, "config");
        this.sessionManager = Objects.requireNonNull(sessionManager, "sessionManager");
        this.perception = Objects.requireNonNull(perception, "perception");
        this.motorService = Objects.requireNonNull(motorService, "motorService");
        this.activeProbePort = Objects.requireNonNull(activeProbePort, "activeProbePort");
        this.diagnosticsSink = Objects.requireNonNull(diagnosticsSink, "diagnosticsSink");
        this.lockManager = Objects.requireNonNull(lockManager, "lockManager");
        this.restrictionRegistry = Objects.requireNonNull(restrictionRegistry, "restrictionRegistry");
        this.permitIssuer = Objects.requireNonNull(permitIssuer, "permitIssuer");
        this.gatePipeline = Objects.requireNonNull(gatePipeline, "gatePipeline");

        this.permitIssuer.bindAuthorizationView(new KernelAuthorizationView());
        this.sessionManager.addInvalidationHook(new SessionManager.SessionInvalidationHook() {

            @Override
            public void onBeforeSessionInvalidated(SessionId previousSessionId, String reason) {
                handleSessionInvalidated(previousSessionId, reason);
            }
        });
        this.motorService.setReportListener(this);
        this.activeProbePort.setCompletionListener(this);
    }

    void requireClientThread() {
        if (Thread.currentThread() != clientThread) {
            offThreadCalls.incrementAndGet();
            throw new IllegalStateException("运行时操作只能在客户端主线程执行");
        }
    }

    void bindPluginLookup(PluginRegistrationLookup pluginLookup) {
        this.pluginLookup = Objects.requireNonNull(pluginLookup, "pluginLookup");
    }

    void onPluginUnregistered(String pluginId) {
        if (pluginId == null || pluginId.trim().isEmpty()) {
            return;
        }
        String cleanId = pluginId.trim();
        List<TaskId> toCancel = new ArrayList<TaskId>();
        for (ManagedTask task : tasks.values()) {
            if (!task.state.isTerminal() && task.pluginId.equals(cleanId)) {
                toCancel.add(task.taskId);
            }
        }
        for (TaskId taskId : toCancel) {
            cancelTaskInternal(taskId, "PLUGIN_UNREGISTERED");
        }
    }

    @Override
    public TaskSnapshot submitTask(FlowTask task) {
        return submitTask(task, null, null);
    }

    TaskSnapshot submitTask(FlowTask task, String callerPlugin, BooleanSupplier registrationActive) {
        requireClientThread();
        Objects.requireNonNull(task, "task");
        TaskId taskId = Objects.requireNonNull(task.taskId(), "task.taskId()");
        String pluginId = requireNonBlank(task.pluginId(), "task.pluginId()");
        String title = task.title();
        if (title == null) {
            title = taskId.value();
        }
        long now = clock.monotonicNanos();

        // Validate after reading plugin-provided properties once. The plugin may have been reloaded meanwhile.
        if (callerPlugin != null && !callerPlugin.equals(pluginId)) {
            recordSimpleGateReject(GateId.G01, "TASK_IDENTITY_MISMATCH", "插件不能代其他插件提交任务",
                taskId, TaskGeneration.INITIAL, callerPlugin);
            return new TaskSnapshot(taskId, TaskGeneration.INITIAL, callerPlugin, TaskState.CANCELLED, title, null,
                "TASK_IDENTITY_MISMATCH", now);
        }
        if ((registrationActive != null && !registrationActive.getAsBoolean()) || !isPluginRegistered(pluginId)) {
            recordSimpleGateReject(GateId.G02, "PLUGIN_UNREGISTERED", "插件未启用或当前上下文已失效",
                taskId, TaskGeneration.INITIAL, pluginId);
            return new TaskSnapshot(taskId, TaskGeneration.INITIAL, pluginId, TaskState.CANCELLED, title, null,
                "PLUGIN_UNREGISTERED", now);
        }
        if (tasks.containsKey(taskId) || terminalTasks.containsKey(taskId)) {
            throw new IllegalStateException("TaskId already submitted: " + taskId);
        }

        Optional<SessionId> activeSession = sessionManager.currentSessionId();
        Optional<DimensionId> activeDim = sessionManager.currentDimensionId();
        if (!activeSession.isPresent() || !activeDim.isPresent()) {
            recordSimpleGateReject(
                GateId.G01,
                "SESSION_STALE",
                "Cannot submit task without an active world session",
                taskId,
                TaskGeneration.INITIAL,
                pluginId);
            return new TaskSnapshot(
                taskId,
                TaskGeneration.INITIAL,
                pluginId,
                TaskState.CANCELLED,
                title,
                null,
                "SESSION_STALE",
                now);
        }

        ManagedTask managed = new ManagedTask(
            task,
            taskId,
            pluginId,
            title,
            activeSession.get(),
            activeDim.get(),
            sessionManager.currentWorldKey().orElse(null),
            now);
        tasks.put(taskId, managed);

        safeOpenTaskArchive(taskId, activeSession.get(), pluginId, title, clock.epochMillis());
        recordLifecycleEvent(managed, "TASK_SUBMITTED", "Task queued: " + title);
        return managed.snapshot();
    }

    @Override
    public Optional<TaskSnapshot> taskSnapshot(TaskId taskId) {
        requireClientThread();
        Objects.requireNonNull(taskId, "taskId");
        ManagedTask managed = tasks.get(taskId);
        return Optional.ofNullable(managed == null ? terminalTasks.get(taskId) : managed.snapshot());
    }

    @Override
    public List<TaskSnapshot> activeTasks() {
        requireClientThread();
        List<TaskSnapshot> active = new ArrayList<TaskSnapshot>();
        for (ManagedTask task : tasks.values()) {
            if (!task.state.isTerminal()) {
                active.add(task.snapshot());
            }
        }
        return Collections.unmodifiableList(active);
    }

    /** Host command. Invalidate every generation before revocation can synchronously deliver a receipt. */
    public void pauseAllByPlayer() {
        requireClientThread();
        if (pausingAll) return;
        pausingAll = true;
        try {
            List<ManagedTask> affected = new ArrayList<>();
            for (ManagedTask task : tasks.values()) {
                task.playerPaused = true;
                if (!task.state.isTerminal() && task.state != TaskState.PAUSED) {
                    task.generationRevoked = true;
                    affected.add(task);
                }
            }
            for (ManagedTask task : affected) {
                if (!task.state.isTerminal()) pause(task, "玩家暂停全部任务");
            }
            if (!affected.isEmpty()) {
                recordGlobalEvent(DiagCategory.TASK_LIFECYCLE, DiagSeverity.INFO,
                    "PLAYER_PAUSE_ALL", "已暂停任务 " + affected.size() + " 项，需手动恢复");
            }
        } finally {
            pausingAll = false;
        }
    }

    @Override
    public void pauseTask(TaskId taskId, String reason) {
        requestPause(taskId, reason, true);
    }

    void requestPause(TaskId taskId, String reason, boolean player) {
        requireClientThread();
        ManagedTask task = tasks.get(Objects.requireNonNull(taskId, "taskId"));
        if (task == null || task.state.isTerminal() || pausingAll) return;
        task.playerPaused |= player;
        if (task.state != TaskState.PAUSED) {
            task.generationRevoked = true;
            pause(task, reason == null || reason.trim().isEmpty() ? "TASK_PAUSED" : reason.trim());
        }
    }

    private void pause(ManagedTask task, String reason) {
        revokeInFlightExecutionForTask(task, reason, true);
        if (task.state.isTerminal()) return;
        task.state = TaskState.PAUSED;
        task.updatedAtMonotonicNanos = clock.monotonicNanos();
        recordLifecycleEvent(task, "TASK_PAUSED", reason);
    }

    void resumeFromPlugin(TaskId taskId) {
        requireClientThread();
        ManagedTask task = tasks.get(taskId);
        if (task != null && task.playerPaused) {
            recordPluginDenial(task.pluginId, "PLAYER_CONFIRMATION_REQUIRED", "玩家暂停的任务只能由玩家恢复");
            return;
        }
        resumeTask(taskId);
    }

    @Override
    public void resumeTask(TaskId taskId) {
        requireClientThread();
        Objects.requireNonNull(taskId, "taskId");
        ManagedTask task = tasks.get(taskId);
        if (task == null || (task.state != TaskState.PAUSED && task.state != TaskState.RECONCILING)) {
            return;
        }
        if (isEmergencyStopped()) {
            recordSimpleGateReject(
                GateId.G01,
                "EMERGENCY_STOPPED",
                "Cannot resume task while emergency stop is active",
                taskId,
                task.generation,
                task.pluginId);
            return;
        }
        if (pausingAll) return;
        if (!sessionManager.isSessionActive(task.sessionId)) {
            recordSimpleGateReject(
                GateId.G01,
                "SESSION_STALE",
                "Cannot resume task from a previous session",
                taskId,
                task.generation,
                task.pluginId);
            return;
        }
        if (!isPluginRegistered(task.pluginId)) {
            cancelTaskInternal(taskId, "PLUGIN_UNREGISTERED");
            return;
        }
        if (restrictionRegistry.hasRestrictionsForTask(task.worldKey, taskId)) {
            recordSimpleGateReject(
                GateId.G03,
                "UNRESOLVED_EFFECT",
                "Cannot resume task until its unresolved resource restrictions are cleared",
                taskId,
                task.generation,
                task.pluginId);
            return;
        }

        // Allocate strictly higher generation on resume; full G01-G07 and group lock re-run on next tick (R02).
        task.generation = task.generation.next();
        task.controlRevoked = false;
        task.playerPaused = false;
        task.generationRevoked = false;
        task.state = TaskState.RUNNING;
        task.updatedAtMonotonicNanos = clock.monotonicNanos();
        recordLifecycleEvent(task, "TASK_RESUMED", "Resumed with generation " + task.generation.value());
    }

    @Override
    public void cancelTask(TaskId taskId, String reason) {
        requireClientThread();
        Objects.requireNonNull(taskId, "taskId");
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "TASK_CANCELLED" : reason.trim();
        cancelTaskInternal(taskId, effectiveReason);
    }

    @Override
    public void triggerEmergencyStop(String reason) {
        // No task maps, clocks, listeners, game objects or log calls on the requesting worker.
        if (Thread.currentThread() != clientThread) {
            stopRequested.set(true);
            return;
        }
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "EMERGENCY_STOPPED" : reason.trim();

        // Latch emergency stop and immediately revoke all leases & simulated inputs (never depends on diagnostics).
        emergencyStopped = true;
        stopRequested.set(false);
        stopTasks(null, "EMERGENCY_STOPPED", effectiveReason);

        // Best-effort diagnostics record (never blocks stop).
        recordGlobalEvent(DiagCategory.TASK_LIFECYCLE, DiagSeverity.CRITICAL, "EMERGENCY_STOPPED", effectiveReason);
    }

    @Override
    public boolean isEmergencyStopped() {
        return emergencyStopped || stopRequested.get();
    }

    @Override
    public boolean resetEmergencyStop(String confirmationNote) {
        requireClientThread();
        if (!emergencyStopped || stopRequested.get()) {
            return false;
        }
        if (confirmationNote == null || confirmationNote.trim().isEmpty()) {
            recordGlobalEvent(
                DiagCategory.TASK_LIFECYCLE,
                DiagSeverity.WARN,
                "EMERGENCY_STOP_RESET_REJECTED",
                "Emergency stop reset requires a non-blank player confirmation note");
            return false;
        }
        emergencyStopped = false;
        recordGlobalEvent(
            DiagCategory.TASK_LIFECYCLE,
            DiagSeverity.INFO,
            "EMERGENCY_STOP_RESET",
            confirmationNote.trim());
        return true;
    }

    @Override
    public List<UnresolvedRestriction> unresolvedRestrictions() {
        requireClientThread();
        return restrictionRegistry.listRestrictions(sessionManager.currentWorldKey().orElse(null));
    }

    @Override
    public boolean reconcileAndClearRestriction(ResourceKey resourceKey, String confirmationNote) {
        requireClientThread();
        Objects.requireNonNull(resourceKey, "resourceKey");
        if (confirmationNote == null || confirmationNote.trim().isEmpty()) {
            recordGlobalEvent(
                DiagCategory.TASK_LIFECYCLE,
                DiagSeverity.WARN,
                "RESTRICTION_CLEAR_REJECTED",
                "Clearing an unresolved restriction requires a non-blank confirmation note");
            return false;
        }
        WorldKey worldKey = sessionManager.currentWorldKey().orElse(null);
        Optional<UnresolvedRestriction> cleared = restrictionRegistry.clearExplicitly(worldKey, resourceKey);
        if (!cleared.isPresent()) {
            return false;
        }
        Map<String, String> details = new LinkedHashMap<String, String>();
        details.put("resourceKey", cleared.get().resourceKey().toString());
        details.put("confirmationNote", confirmationNote.trim());
        details.put("originActionId", cleared.get().actionId().value());
        TaskId owner = cleared.get().taskId();
        if (!restrictionRegistry.hasRestrictionsForTask(worldKey, owner)) {
            protectArchive(owner, false);
        }
        recordGlobalEventWithDetails(
            DiagCategory.TASK_LIFECYCLE,
            DiagSeverity.INFO,
            "RESTRICTION_CLEARED",
            "Unresolved restriction explicitly cleared after reconciliation",
            details);
        return true;
    }

    /**
     * Records the attempted reconciliation. A snapshot alone cannot establish the action outcome.
     */
    public boolean reconcileRestrictionWithTrustedSync(
        ResourceKey resourceKey,
        ContainerInventorySnapshot syncSnapshot) {
        requireClientThread();
        Objects.requireNonNull(resourceKey, "resourceKey");
        Objects.requireNonNull(syncSnapshot, "syncSnapshot");
        WorldKey worldKey = sessionManager.currentWorldKey().orElse(null);
        SessionId activeSession = sessionManager.currentSessionId().orElse(null);
        Optional<UnresolvedRestriction> pending = restrictionRegistry.getRestriction(worldKey, resourceKey);
        UnresolvedRestrictionRegistry.SyncRejection rejection =
            restrictionRegistry.syncRejection(pending, activeSession, syncSnapshot);
        Map<String, String> details = new LinkedHashMap<String, String>();
        details.put("resourceKey", resourceKey.toString());
        details.put("syncTarget", syncSnapshot.targetRef().toString());
        details.put("telemetrySource", syncSnapshot.stamp().telemetrySource().name());
        details.put("capturedAtNanos", Long.toString(syncSnapshot.stamp().capturedAtMonotonicNanos()));
        details.put("itemSlotCount", Integer.toString(syncSnapshot.itemSlots().size()));
        pending.ifPresent(restriction -> details.put("originActionId", restriction.actionId().value()));
        recordGlobalEventWithDetails(
            DiagCategory.TASK_LIFECYCLE,
            DiagSeverity.WARN,
            "RESTRICTION_SYNC_" + rejection.name(),
            "拒绝自动解除未决限制：" + rejection.message,
            details);
        return false;
    }

    @Override
    public GateDecision previewGates(ActionRequest request, List<GateCheck> pluginChecks) {
        requireClientThread();
        return gatePipeline.preview(request, pluginChecks, gateContext);
    }

    public Optional<GateDecision> lastGateDecision(TaskId taskId) {
        requireClientThread();
        ManagedTask task = tasks.get(Objects.requireNonNull(taskId, "taskId"));
        return Optional.ofNullable(task == null ? terminalDecisions.get(taskId) : task.lastGateDecision);
    }

    /**
     * Advances the runtime kernel by one client main-thread tick: checks lease expiry, probe
     * timeouts, passive refresh wakeups, and dispatches runnable tasks through G01-G07.
     */
    public void onClientTick() {
        onClientTick(true);
    }

    private void applyRequestedStop() {
        if (stopRequested.get()) triggerEmergencyStop("后台请求急停");
    }

    public void onClientTick(boolean allowDispatch) {
        requireClientThread();
        applyRequestedStop();
        int refused = offThreadCalls.getAndSet(0);
        if (refused > 0) {
            recordGlobalEvent(DiagCategory.UNCAUGHT_ERROR, DiagSeverity.WARN, "CLIENT_THREAD_REQUIRED",
                "已拒绝非客户端线程操作，次数 " + refused);
        }
        dispatchAllowed = allowDispatch;
        long now = clock.monotonicNanos();

        // A foreground screen inhibits dispatch only. The motor yields its input while it is visible.
        // 1. Expire overdue continuous control leases and stop simulated inputs immediately (A02).
        // PermitIssuer notifies onLeaseRevoked synchronously to release locks, reservations, and task state.
        permitIssuer.expireOverdueLeases(now);

        // 2. Check active probe timeouts (A05).
        checkPendingProbeTimeouts(now);
        // 3. Check passive crosshair telemetry waits (A03/A05).
        checkPassiveWaits(now);

        applyRequestedStop();
        // 4. Advance MotorService and ActiveProbePort ticks.
        motorService.onClientTick(now);
        activeProbePort.onClientTick(now);

        // Passive waits hold no permit or group lock. Even an inhibited dispatcher must expire them.
        List<ManagedTask> candidates = new ArrayList<>(tasks.values());
        for (ManagedTask task : candidates) {
            if (task.passiveDeadline.isPresent() && !task.generationRevoked && !task.state.isTerminal()
                && now >= task.passiveDeadline.getAsLong()) {
                finishTaskTerminal(task, TaskState.FAILED, "PASSIVE_WAIT_TIMEOUT", "等待可信同步超时，未重发操作");
            }
        }
        if (!allowDispatch) {
            return;
        }

        // 5. Schedule runnable tasks (QUEUED or idle RUNNING).
        for (ManagedTask task : candidates) {
            if (task.state != TaskState.QUEUED && task.state != TaskState.RUNNING
                && !(task.state == TaskState.WAITING && task.passiveDeadline.isPresent())) {
                continue;
            }
            if (task.generationRevoked) {
                continue;
            }
            if (task.inFlightAtomicActionId != null || task.activeLeaseId != null) {
                continue;
            }
            stepTask(task, now);
            applyRequestedStop();
        }
    }

    @Override
    public void onAtomicExecutionReport(MotorExecutionReport report) {
        requireClientThread();
        Objects.requireNonNull(report, "report");
        ActionId actionId = report.actionId();

        if (settledActionIds.contains(actionId)) {
            recordActionTrace(
                null,
                actionId,
                "DUPLICATE_ATOMIC_RECEIPT",
                "Duplicate atomic receipt ignored for already-settled ActionId: " + actionId.value());
            return;
        }

        PendingAtomicAttempt pending = pendingAtomics.get(actionId);
        if (pending == null) {
            recordActionTrace(
                null,
                actionId,
                "LATE_OR_UNKNOWN_ATOMIC_RECEIPT",
                "Late or unmatched atomic receipt logged without reviving any task: " + report.state());
            return;
        }

        ManagedTask task = pending.task;
        if (task.state.isTerminal() || task.generationRevoked || !task.generation.equals(pending.generation)
            || !actionId.equals(task.inFlightAtomicActionId)) {
            recordActionTrace(null, actionId, "LATE_ATOMIC_RECEIPT", "已撤销动作的回执仅记录，不再结算");
            return;
        }
        if (report.state() == ActionOutcomeState.PENDING) {
            // Still awaiting protocol confirmation; never resend or release lock yet.
            return;
        }

        // Settle strictly once per ActionId (specs/platform-core.md §2.2).
        pendingAtomics.remove(actionId);
        settledActionIds.add(actionId);
        task.inFlightAtomicActionId = null;
        Set<ResourceKey> affected = resolveAffectedResources(report, pending.scope);
        if (report.state() == ActionOutcomeState.UNKNOWN) {
            // Revoke before any callback can deliver a second result for this generation.
            task.generationRevoked = true;
            task.state = TaskState.RECONCILING;
            raiseRestrictions(pending, report.reasonCode().isEmpty() ? "OUTCOME_UNKNOWN" : report.reasonCode(),
                report.message().isEmpty() ? "动作结果无法确认" : report.message(),
                report.completedAtMonotonicNanos());
            revokeControl(task, "OUTCOME_UNKNOWN", false);
        }

        lockManager.release(pending.lockHandle);
        safeReleaseDiagnosticsReservation(actionId);

        ActionOutcome outcome = new ActionOutcome(
            actionId,
            report.state(),
            report.reasonCode(),
            report.message(),
            report.verifiedUnits(),
            affected,
            report.completedAtMonotonicNanos(),
            confirmedWindow(pending, report));
        task.lastOutcome = outcome;
        task.updatedAtMonotonicNanos = clock.monotonicNanos();

        recordActionTrace(
            task,
            actionId,
            "ATOMIC_" + report.state().name(),
            "Atomic action settled as " + report.state()
                + " (verifiedUnits=" + report.verifiedUnits()
                + ", unrelatedMutation=" + report.unrelatedMutationObserved() + ")");

        if (report.state() == ActionOutcomeState.UNKNOWN) {
            recordLifecycleEvent(task, "TASK_RECONCILING", "Action ended UNKNOWN; awaiting resource reconciliation");
        }
    }

    private ContainerSessionId confirmedWindow(PendingAtomicAttempt pending, MotorExecutionReport report) {
        if (report.state() != ActionOutcomeState.CONFIRMED || !report.containerSessionId().isPresent()) {
            return null;
        }
        ContainerSessionId window = report.containerSessionId().get();
        ActionRequest request = pending.request;
        boolean opening = request.actionKind() == ActionKind.OPEN_CONTAINER;
        boolean boundOperation = request.actionKind() == ActionKind.CONTAINER_CLICK
            || request.actionKind() == ActionKind.ATOMIC_TRANSFER;
        if (!opening && (!boundOperation || !report.containerSessionId().equals(request.containerSessionId()))) {
            return null;
        }
        if (!GatePipeline.belongsToRequest(window, request)) {
            return null;
        }
        try {
            return report.containerSessionId().equals(motorService.activeContainerSession()) ? window : null;
        } catch (RuntimeException | LinkageError ex) {
            recordTaskUncaughtError(pending.task, "WINDOW_LOOKUP_FAILED", ex);
            return null;
        }
    }

    @Override
    public void onControlLeaseReport(ControlLeaseReport report) {
        requireClientThread();
        Objects.requireNonNull(report, "report");
        ActiveLeaseAttempt attempt = activeLeases.get(report.leaseId());
        recordLeaseReportEvent(report);

        if (attempt == null) {
            return;
        }

        if (report.state() == ControlLeaseState.ACTIVE) {
            return;
        }

        activeLeases.remove(report.leaseId());
        permitIssuer.clearCompletedLease(report.leaseId());
        lockManager.release(attempt.lockHandle);
        safeReleaseDiagnosticsReservation(attempt.actionId);

        ManagedTask task = attempt.task;
        if (report.leaseId().equals(task.activeLeaseId)) {
            task.activeLeaseId = null;
        }

        // Losing a window can invalidate this lease, never another task or the entire queue.
        if (report.state() == ControlLeaseState.REVOKED_EMERGENCY_STOP) {
            if (!emergencyStopped) {
                triggerEmergencyStop(report.reasonCode().isEmpty() ? "EMERGENCY_STOPPED" : report.reasonCode());
            }
            return;
        }

        if (task.state.isTerminal() || task.generationRevoked || !task.generation.equals(attempt.generation)) {
            return;
        }

        ActionOutcomeState outcomeState = report.state() == ControlLeaseState.COMPLETED
            ? ActionOutcomeState.CONFIRMED
            : ActionOutcomeState.REJECTED;
        if (report.state() == ControlLeaseState.EXPIRED || report.state() == ControlLeaseState.BLOCKED) {
            permitIssuer.releaseLeaseControl(attempt.lease,
                report.reasonCode().isEmpty() ? report.state().name() : report.reasonCode());
        }

        task.lastOutcome = new ActionOutcome(
            attempt.actionId,
            outcomeState,
            report.reasonCode().isEmpty() ? report.state().name() : report.reasonCode(),
            report.message(),
            outcomeState == ActionOutcomeState.CONFIRMED ? 1L : 0L,
            attempt.canonicalResources,
            report.reportedAtMonotonicNanos());
        task.updatedAtMonotonicNanos = clock.monotonicNanos();
    }

    @Override
    public void onProbeCompleted(ProbeCompletionEvent event) {
        requireClientThread();
        Objects.requireNonNull(event, "event");
        PendingProbeAttempt waiter = pendingProbes.remove(event.probeActionId());
        if (waiter == null) {
            recordPerceptionEvent(
                null,
                event.probeActionId(),
                "LATE_PROBE_IGNORED",
                "Late or unmatched probe completion ignored: " + event.state());
            return;
        }

        // First release probe lock and unused reservation before evaluating wakeup (specs/platform-core.md §3).
        lockManager.release(waiter.probeLockHandle);
        safeReleaseDiagnosticsReservation(event.probeActionId());

        ManagedTask task = waiter.task;
        if (waiter.wokenUp) {
            return;
        }

        if (isEmergencyStopped()
            || task.state != TaskState.WAITING
            || task.generationRevoked
            || !task.generation.equals(waiter.generation)
            || !sessionManager.isSessionActive(task.sessionId)) {
            recordPerceptionEvent(
                task,
                event.probeActionId(),
                "STALE_PROBE_DISCARDED",
                "Probe completion arrived for revoked/paused/stale task; ignored");
            return;
        }

        waiter.wokenUp = true;
        long now = clock.monotonicNanos();
        if (Math.max(now, event.completedAtMonotonicNanos()) >= waiter.timeoutAtNanos) {
            failRefreshTimeout(task, waiter.originalRequest, waiter.timeoutAtNanos);
            return;
        }
        if (!event.sessionId().equals(task.sessionId) || !event.targetRef().equals(waiter.originalRequest.targetRef())) {
            failWaitingTask(task, waiter.originalRequest, "TARGET_CHANGED", "探测回包的会话或目标与等待中的请求不匹配");
            return;
        }

        if (event.state() != ProbeCompletionState.COMPLETED_FRESH) {
            String reason = event.reasonCode().isEmpty() ? event.state().name() : event.reasonCode();
            failWaitingTask(
                task,
                waiter.originalRequest,
                reason,
                event.message().isEmpty() ? "Active telemetry probe did not produce fresh evidence" : event.message());
            return;
        }

        // Verify the refreshed telemetry actually satisfies required fields before waking (A05).
        GatePipeline.TelemetryCheckResult check = gatePipeline.checkTelemetrySatisfaction(
            event.telemetrySnapshot().get(),
            waiter.originalRequest,
            sessionManager.currentSessionId().orElse(null),
            sessionManager.currentDimensionId().orElse(null),
            now);
        if (!check.satisfied) {
            failWaitingTask(task, waiter.originalRequest, check.reasonCode, check.message);
            return;
        }

        // Wake up strictly once with a fresh ActionId linked to the original ActionId, re-entering G01 (A03).
        if (!dispatchAllowed) {
            // The single probe completed. Wait for dispatch without renewing its budget or deadline.
            pendingPassiveWaits.put(task.taskId, new PassiveWaitAttempt(task, waiter.generation,
                waiter.originalRequest, waiter.timeoutAtNanos));
            recordActionTrace(task, waiter.probeActionId, "REFRESH_READY", "等待界面关闭后重新核验");
            return;
        }
        wakeAndRecheckFromG01(task, waiter.originalRequest, now);
    }

    private Optional<VerifiedWindow> ownedWindow(ManagedTask task) {
        if (task.lastOutcome == null || !task.lastOutcome.containerSessionId().isPresent()) return Optional.empty();
        ContainerSessionId window = task.lastOutcome.containerSessionId().get();
        if (!window.taskId().equals(task.taskId) || !window.targetRef().sessionId().equals(task.sessionId)
            || !motorService.activeContainerSession().filter(window::equals).isPresent()) return Optional.empty();
        SpatialAccessDecision access = perception.evaluateSpatialAccess(window.targetRef(), AccessCapability.VIEW);
        if (access == null || !access.allowed() || access.capability() != AccessCapability.VIEW) return Optional.empty();
        return motorService.verifiedWindow(window)
            .filter(snapshot -> window.equals(snapshot.window()) && task.generation.equals(snapshot.generation()));
    }

    private void stepTask(ManagedTask task, long now) {
        if (task.state == TaskState.QUEUED) {
            task.state = TaskState.RUNNING;
            task.updatedAtMonotonicNanos = now;
        }

        TaskGeneration executing = task.generation;
        PerceptionView queries = new PerceptionView(perception,
            () -> !task.generationRevoked && executing.equals(task.generation));
        OptionalLong wait = OptionalLong.empty();
        Optional<ActionRequest> nextOpt;
        try {
            TaskExecutionView view = new DefaultTaskExecutionView(
                task.sessionId, executing, queries, task.lastOutcome, now, ownedWindow(task));
            nextOpt = Objects.requireNonNull(task.flowTask.nextAction(view), "nextAction");
            if (!nextOpt.isPresent()) {
                wait = Objects.requireNonNull(task.flowTask.passiveWaitDeadlineNanos(), "passive wait");
            }
        } catch (RuntimeException | LinkageError ex) {
            recordTaskUncaughtError(task, "TASK_NEXT_ACTION_EXCEPTION", ex);
            finishTaskTerminal(task, TaskState.FAILED, "TASK_EXCEPTION", ex.getMessage());
            return;
        } finally {
            queries.revoke();
        }
        if (task.generationRevoked || !executing.equals(task.generation)) {
            recordActionTrace(task, null, "TASK_REVOKED", "生成意图期间任务代次已失效");
            return;
        }

        if (!nextOpt.isPresent()) {
            if (task.lastOutcome != null
                && (task.lastOutcome.state() == ActionOutcomeState.NOT_SENT
                    || task.lastOutcome.state() == ActionOutcomeState.REJECTED
                    || task.lastOutcome.state() == ActionOutcomeState.UNKNOWN)) {
                String code = task.lastOutcome.reasonCode().isEmpty()
                    ? "ACTION_" + task.lastOutcome.state().name()
                    : task.lastOutcome.reasonCode();
                finishTaskTerminal(task, TaskState.FAILED, code, task.lastOutcome.message());
            } else if (wait.isPresent()) {
                boolean first = !task.passiveDeadline.isPresent();
                long deadline = Math.min(wait.getAsLong(), task.passiveDeadline.orElse(Long.MAX_VALUE));
                if (deadline <= now) {
                    finishTaskTerminal(task, TaskState.FAILED, "PASSIVE_WAIT_TIMEOUT", "等待可信同步超时");
                    return;
                }
                task.passiveDeadline = OptionalLong.of(deadline);
                task.state = TaskState.WAITING;
                if (first) recordLifecycleEvent(task, "PASSIVE_WAIT", "等待已有证据更新");
            } else {
                finishTaskTerminal(task, TaskState.SUCCEEDED, null, "Task completed successfully");
            }
            return;
        }

        if (task.passiveDeadline.isPresent()) {
            task.passiveDeadline = OptionalLong.empty();
            task.state = TaskState.RUNNING;
            recordLifecycleEvent(task, "PASSIVE_WAIT_ENDED", "重新从 G01 核验下一步");
        }
        ActionRequest request = nextOpt.get();
        task.currentStepId = request.stepId();
        dispatchThroughPipeline(task, request);
    }

    private void dispatchThroughPipeline(ManagedTask task, ActionRequest request) {
        long now = clock.monotonicNanos();
        GateEvaluationResult result = gatePipeline.evaluateLive(
            task.snapshot(), request, task.flowTask::gateChecks, gateContext);
        task.lastGateDecision = result.decision();
        // A pause can arrive inside a plugin rule or feasibility callback. Never convert it into cancellation.
        if (task.generationRevoked || task.state.isTerminal()) return;
        task.updatedAtMonotonicNanos = now;

        if (result.decision().status() == GateDecisionStatus.REJECT) {
            GateReason reason = result.decision().reason().get();
            task.lastOutcome = new ActionOutcome(
                request.actionId(),
                ActionOutcomeState.NOT_SENT,
                reason.reasonCode(),
                reason.message(),
                0L,
                request.requiredResources(),
                now);
            if (isFatalToTask(reason.reasonCode())) {
                finishTaskTerminal(task, TaskState.CANCELLED, reason.reasonCode(), reason.message());
            }
            return;
        }

        if (result.decision().status() == GateDecisionStatus.DEFER_FOR_REFRESH) {
            beginBoundedAutoRefresh(task, request, result.passiveCrosshairMatch(), now);
            return;
        }

        // GateDecisionStatus.ALLOW — dispatch atomic permit or continuous lease.
        ResourceLockHandle lockHandle = result.lockHandle().get();
        Set<ResourceKey> canonicalResources = result.canonicalResources();

        if (request.executionMode() == ExecutionMode.ATOMIC_PERMIT) {
            ActionPermit permit = result.actionPermit().get();
            if (!permitIssuer.consumePermit(permit, clock.monotonicNanos())) {
                lockManager.release(lockHandle);
                safeReleaseDiagnosticsReservation(request.actionId());
                task.lastOutcome = new ActionOutcome(
                    request.actionId(),
                    ActionOutcomeState.NOT_SENT,
                    "PERMIT_INVALID",
                    "Atomic permit failed single-use consumption check",
                    0L,
                    canonicalResources,
                    clock.monotonicNanos());
                return;
            }

            PendingAtomicAttempt attempt = new PendingAtomicAttempt(
                task,
                task.generation,
                request,
                lockHandle,
                permit.resourceScope().get());
            pendingAtomics.put(request.actionId(), attempt);
            task.inFlightAtomicActionId = request.actionId();

            MotorExecutionReport immediate;
            try {
                immediate = motorService.executeAtomic(permit);
            } catch (RuntimeException | LinkageError ex) {
                recordTaskUncaughtError(task, "MOTOR_EXECUTE_EXCEPTION", ex);
                // Sending boundary is unknown when motor throws -> treat as UNKNOWN, never auto-retry!
                onAtomicExecutionReport(new MotorExecutionReport(
                    request.actionId(),
                    ActionOutcomeState.UNKNOWN,
                    "MOTOR_EXCEPTION",
                    ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage(),
                    0L,
                    request.containerSessionId().orElse(null),
                    Collections.<SlotSnapshot>emptyList(),
                    Collections.<SlotSnapshot>emptyList(),
                    canonicalResources,
                    false,
                    clock.monotonicNanos()));
                return;
            }

            if (immediate != null
                && immediate.state() != ActionOutcomeState.PENDING
                && pendingAtomics.containsKey(request.actionId())) {
                onAtomicExecutionReport(immediate);
            }
            return;
        }

        // ExecutionMode.CONTINUOUS_LEASE
        ControlLease lease = result.controlLease().get();
        ActiveLeaseAttempt leaseAttempt = new ActiveLeaseAttempt(
            task,
            task.generation,
            request.actionId(),
            lease,
            lockHandle,
            canonicalResources);
        activeLeases.put(lease.leaseId(), leaseAttempt);
        task.activeLeaseId = lease.leaseId();

        ControlLeaseReport immediateReport;
        try {
            immediateReport = motorService.startOrContinueLease(lease);
        } catch (RuntimeException | LinkageError ex) {
            recordTaskUncaughtError(task, "MOTOR_LEASE_EXCEPTION", ex);
            permitIssuer.revokeLease(lease.leaseId(), "MOTOR_LEASE_EXCEPTION");
            activeLeases.remove(lease.leaseId());
            task.activeLeaseId = null;
            lockManager.release(lockHandle);
            safeReleaseDiagnosticsReservation(request.actionId());
            task.lastOutcome = new ActionOutcome(
                request.actionId(),
                ActionOutcomeState.REJECTED,
                "MOTOR_LEASE_EXCEPTION",
                ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage(),
                0L,
                canonicalResources,
                clock.monotonicNanos());
            return;
        }

        if (immediateReport != null
            && immediateReport.state() != ControlLeaseState.ACTIVE
            && activeLeases.containsKey(lease.leaseId())) {
            onControlLeaseReport(immediateReport);
        }
    }

    private void beginBoundedAutoRefresh(
        ManagedTask task,
        ActionRequest originalRequest,
        boolean passiveCrosshairMatch,
        long now) {
        // Original action remains NOT_SENT; G03 lock & unused reservation were already released by GatePipeline.
        String stepKey = stepRefreshKey(task.generation, originalRequest.stepId());
        int priorCount = task.stepRefreshCounts.containsKey(stepKey) ? task.stepRefreshCounts.get(stepKey).intValue() : 0;
        task.stepRefreshCounts.put(stepKey, Integer.valueOf(priorCount + 1));

        task.state = TaskState.WAITING;
        task.updatedAtMonotonicNanos = now;
        recordActionTrace(
            task,
            originalRequest.actionId(),
            "G04_DEFER_FOR_REFRESH",
            "Step entered WAITING for bounded single telemetry refresh (passive=" + passiveCrosshairMatch + ")");

        long timeoutAt = now + config.probeTimeoutNanos();
        if (originalRequest.deadlineMonotonicNanos() > 0L && originalRequest.deadlineMonotonicNanos() < timeoutAt) {
            timeoutAt = originalRequest.deadlineMonotonicNanos();
        }

        if (passiveCrosshairMatch) {
            pendingPassiveWaits.put(
                task.taskId,
                new PassiveWaitAttempt(task, task.generation, originalRequest, timeoutAt));
            return;
        }

        ActionId probeActionId = idGenerator.nextProbeActionId(originalRequest.actionId());
        Map<String, String> probeParams = new LinkedHashMap<String, String>(1);
        probeParams.put("sourceActionId", originalRequest.actionId().value());
        ActionRequest probeRequest = new ActionRequest(
            probeActionId,
            originalRequest.taskId(),
            originalRequest.generation(),
            originalRequest.stepId(),
            originalRequest.pluginId(),
            ActionKind.ACTIVE_PROBE,
            ExecutionMode.ATOMIC_PERMIT,
            originalRequest.targetRef(),
            AccessCapability.VIEW,
            null,
            EvidenceRequirement.NONE,
            Collections.singleton(originalRequest.targetRef().resourceKey()),
            probeParams,
            timeoutAt);

        GateEvaluationResult probeGate = gatePipeline.evaluateLive(
            task.snapshot(),
            probeRequest,
            Collections::emptyList,
            gateContext);
        if (!probeGate.decision().isAllowed()) {
            GateReason reason = probeGate.decision().reason().get();
            failWaitingTask(task, originalRequest, reason.reasonCode(), reason.message());
            return;
        }

        ActionPermit probePermit = probeGate.actionPermit().get();
        ResourceLockHandle probeLock = probeGate.lockHandle().get();
        if (!permitIssuer.consumePermit(probePermit, clock.monotonicNanos())) {
            lockManager.release(probeLock);
            safeReleaseDiagnosticsReservation(probeActionId);
            failWaitingTask(task, originalRequest, "PERMIT_INVALID", "Probe permit failed consumption check");
            return;
        }

        PendingProbeAttempt probeWaiter = new PendingProbeAttempt(
            task,
            task.generation,
            originalRequest,
            probeActionId,
            probeLock,
            timeoutAt);
        pendingProbes.put(probeActionId, probeWaiter);

        ProbeDispatchResult dispatchResult;
        try {
            dispatchResult = activeProbePort.dispatchProbe(probePermit);
        } catch (RuntimeException | LinkageError ex) {
            pendingProbes.remove(probeActionId);
            lockManager.release(probeLock);
            safeReleaseDiagnosticsReservation(probeActionId);
            recordTaskUncaughtError(task, "PROBE_DISPATCH_EXCEPTION", ex);
            failWaitingTask(
                task,
                originalRequest,
                "PROBE_DISPATCH_FAILED",
                ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            return;
        }

        if (pendingProbes.containsKey(probeActionId)) {
            if (dispatchResult != null && dispatchResult.state() == ActionOutcomeState.PENDING) {
                return;
            }
            if (dispatchResult != null && dispatchResult.state() == ActionOutcomeState.CONFIRMED) {
                // Synchronous probe confirmation without an onProbeCompleted callback: settle immediately
                // through onProbeCompleted so lock, diagnostics reservation, and single wakeup are unified.
                Optional<TargetTelemetrySnapshot> latestTelemetry =
                    perception.latestTelemetry(originalRequest.targetRef());
                ProbeCompletionEvent syntheticEvent = latestTelemetry.isPresent()
                    ? new ProbeCompletionEvent(
                        probeActionId,
                        originalRequest.targetRef().sessionId(),
                        originalRequest.targetRef(),
                        ProbeCompletionState.COMPLETED_FRESH,
                        dispatchResult.reasonCode().isEmpty() ? "OK" : dispatchResult.reasonCode(),
                        dispatchResult.message(),
                        latestTelemetry.get(),
                        dispatchResult.dispatchedAtMonotonicNanos())
                    : new ProbeCompletionEvent(
                        probeActionId,
                        originalRequest.targetRef().sessionId(),
                        originalRequest.targetRef(),
                        ProbeCompletionState.FAILED_STALE_OR_MISSING,
                        dispatchResult.reasonCode().isEmpty() ? "EVIDENCE_UNKNOWN" : dispatchResult.reasonCode(),
                        dispatchResult.message().isEmpty()
                            ? "Synchronous probe confirmed without publishing telemetry snapshot"
                            : dispatchResult.message(),
                        null,
                        dispatchResult.dispatchedAtMonotonicNanos());
                onProbeCompleted(syntheticEvent);
                return;
            }
            pendingProbes.remove(probeActionId);
            lockManager.release(probeLock);
            safeReleaseDiagnosticsReservation(probeActionId);
            String code = (dispatchResult == null || dispatchResult.reasonCode().isEmpty())
                ? "PROBE_DISPATCH_REJECTED"
                : dispatchResult.reasonCode();
            String msg = dispatchResult == null ? "Probe dispatch returned null" : dispatchResult.message();
            failWaitingTask(task, originalRequest, code, msg);
        }
    }

    private void wakeAndRecheckFromG01(ManagedTask task, ActionRequest originalRequest, long now) {
        task.state = TaskState.RUNNING;
        task.updatedAtMonotonicNanos = now;

        ActionId retryActionId = idGenerator.nextActionId(originalRequest.actionId());
        recordActionTrace(
            task,
            retryActionId,
            "G04_REFRESH_WAKEUP",
            "Waking waiting step once with fresh ActionId " + retryActionId.value() + " to re-enter G01");

        ActionRequest retryRequest = new ActionRequest(
            retryActionId,
            originalRequest.taskId(),
            originalRequest.generation(),
            originalRequest.stepId(),
            originalRequest.pluginId(),
            originalRequest.actionKind(),
            originalRequest.executionMode(),
            originalRequest.targetRef(),
            originalRequest.requiredCapability(),
            originalRequest.containerSessionId().orElse(null),
            originalRequest.evidenceRequirement(),
            originalRequest.requiredResources(),
            originalRequest.parameters(),
            originalRequest.deadlineMonotonicNanos());

        dispatchThroughPipeline(task, retryRequest);
    }

    private void checkPendingProbeTimeouts(long now) {
        if (pendingProbes.isEmpty()) {
            return;
        }
        List<ActionId> timedOutIds = new ArrayList<ActionId>();
        for (PendingProbeAttempt waiter : pendingProbes.values()) {
            if (now >= waiter.timeoutAtNanos) {
                timedOutIds.add(waiter.probeActionId);
            }
        }
        for (ActionId probeId : timedOutIds) {
            PendingProbeAttempt waiter = pendingProbes.remove(probeId);
            if (waiter == null) {
                continue;
            }
            lockManager.release(waiter.probeLockHandle);
            safeReleaseDiagnosticsReservation(waiter.probeActionId);
            if (!waiter.wokenUp
                && waiter.task.state == TaskState.WAITING
                && !waiter.task.generationRevoked
                && waiter.task.generation.equals(waiter.generation)) {
                waiter.wokenUp = true;
                failRefreshTimeout(waiter.task, waiter.originalRequest, waiter.timeoutAtNanos);
            }
        }
    }

    private void checkPassiveWaits(long now) {
        if (pendingPassiveWaits.isEmpty()) {
            return;
        }
        List<PassiveWaitAttempt> snapshot = new ArrayList<PassiveWaitAttempt>(pendingPassiveWaits.values());
        for (PassiveWaitAttempt waiter : snapshot) {
            ManagedTask task = waiter.task;
            if (isEmergencyStopped()
                || task.state != TaskState.WAITING
                || task.generationRevoked
                || !task.generation.equals(waiter.generation)
                || !sessionManager.isSessionActive(task.sessionId)) {
                pendingPassiveWaits.remove(task.taskId);
                continue;
            }

            if (now >= waiter.timeoutAtNanos) {
                pendingPassiveWaits.remove(task.taskId);
                failRefreshTimeout(task, waiter.originalRequest, waiter.timeoutAtNanos);
                continue;
            }
            if (!dispatchAllowed) continue;
            TargetTelemetrySnapshot telemetry = perception.latestTelemetry(waiter.originalRequest.targetRef()).orElse(null);
            GatePipeline.TelemetryCheckResult check = gatePipeline.checkTelemetrySatisfaction(
                telemetry,
                waiter.originalRequest,
                sessionManager.currentSessionId().orElse(null),
                sessionManager.currentDimensionId().orElse(null),
                now);
            if (check.satisfied) {
                pendingPassiveWaits.remove(task.taskId);
                wakeAndRecheckFromG01(task, waiter.originalRequest, now);
            } else if (check.conflicting) {
                pendingPassiveWaits.remove(task.taskId);
                failWaitingTask(task, waiter.originalRequest, check.reasonCode, check.message);
            }
        }
    }

    private void failRefreshTimeout(ManagedTask task, ActionRequest request, long timeoutAtNanos) {
        boolean stepExpired = request.deadlineMonotonicNanos() > 0L && timeoutAtNanos == request.deadlineMonotonicNanos();
        failWaitingTask(task, request, stepExpired ? "DEADLINE_EXCEEDED" : "PROBE_TIMEOUT",
            stepExpired ? "等待遥测期间步骤已到期" : "等待遥测刷新超时");
    }

    private void failWaitingTask(ManagedTask task, ActionRequest originalRequest, String reasonCode, String message) {
        long now = clock.monotonicNanos();
        task.lastOutcome = new ActionOutcome(
            originalRequest.actionId(),
            ActionOutcomeState.NOT_SENT,
            reasonCode,
            message,
            0L,
            originalRequest.requiredResources(),
            now);
        recordActionTrace(task, originalRequest.actionId(), reasonCode, message);
        finishTaskTerminal(task, TaskState.FAILED, reasonCode, message);
    }

    private void handleSessionInvalidated(SessionId previousSessionId, String reason) {
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "SESSION_INVALIDATED" : reason.trim();

        // Immediately revoke permits, leases, and simulated inputs.
        stopTasks(previousSessionId, "SESSION_STALE", effectiveReason);
    }

    private void cancelTaskInternal(TaskId taskId, String reason) {
        ManagedTask task = tasks.get(taskId);
        if (task == null || task.state.isTerminal()) {
            return;
        }
        task.generationRevoked = true;
        revokeInFlightExecutionForTask(task, reason, true);
        finishTaskTerminal(task, TaskState.CANCELLED, reason, reason);
    }

    private void stopTasks(SessionId session, String code, String reason) {
        // Motor cleanup may synchronously report a result. Invalidate generations before callbacks.
        List<ManagedTask> stopping = new ArrayList<>();
        for (ManagedTask task : tasks.values()) {
            if (!task.state.isTerminal() && (session == null || session.equals(task.sessionId))) {
                task.generationRevoked = true;
                stopping.add(task);
            }
        }
        permitIssuer.revokeAll(reason);
        for (ManagedTask task : stopping) {
            revokeInFlightExecutionForTask(task, code, false);
            finishTaskTerminal(task, TaskState.CANCELLED, code, reason);
        }
        cancelAllPendingProbesAndPassiveWaits();
        lockManager.releaseAll();
    }

    private void revokeControl(ManagedTask task, String reason, boolean pendingAtomic) {
        if (task.controlRevoked) return;
        task.controlRevoked = true;
        boolean lease = task.activeLeaseId != null;
        permitIssuer.revokeAllForTask(task.taskId, reason);
        if (lease) return; // The issuer already released this lease and notified its owner.

        if (motorService instanceof MotorTaskRevocation) {
            try {
                ((MotorTaskRevocation) motorService).revokeTask(task.sessionId, task.taskId, task.generation, reason);
                return;
            } catch (RuntimeException | LinkageError failure) {
                recordGlobalEvent(DiagCategory.UNCAUGHT_ERROR, DiagSeverity.ERROR, "MOTOR_REVOCATION_FAILED",
                    "动作撤销失败 " + failure.getClass().getSimpleName());
            }
        }
        // Older exclusive motors can relinquish their only pending action or owned window.
        if ((pendingAtomic || ownsActiveWindow(task)) && activeLeases.isEmpty() && pendingAtomics.isEmpty()) {
            safeReleaseSimulatedInputs(reason);
        }
    }

    private boolean ownsActiveWindow(ManagedTask task) {
        try {
            return motorService.activeContainerSession().filter(window -> task.taskId.equals(window.taskId())).isPresent();
        } catch (RuntimeException | LinkageError ex) {
            recordTaskUncaughtError(task, "WINDOW_LOOKUP_FAILED", ex);
            return false;
        }
    }

    private void revokeInFlightExecutionForTask(ManagedTask task, String reason, boolean individualStop) {
        long now = clock.monotonicNanos();
        PendingAtomicAttempt pending = task.inFlightAtomicActionId == null
            ? null : pendingAtomics.remove(task.inFlightAtomicActionId);
        task.inFlightAtomicActionId = null;
        if (individualStop || motorService instanceof MotorTaskRevocation) {
            revokeControl(task, reason, pending != null);
        } else {
            task.controlRevoked = true; // Global release already ran for all matching generations.
        }

        if (pending != null) {
            raiseRestrictions(pending, reason, "动作等待确认时中断 " + reason, now);
            lockManager.release(pending.lockHandle);
            safeReleaseDiagnosticsReservation(pending.request.actionId());
        }

        // Cancel active lease tracking for this task.
        if (task.activeLeaseId != null) {
            ActiveLeaseAttempt leaseAttempt = activeLeases.remove(task.activeLeaseId);
            if (leaseAttempt != null) {
                lockManager.release(leaseAttempt.lockHandle);
                safeReleaseDiagnosticsReservation(leaseAttempt.actionId);
            }
            task.activeLeaseId = null;
        }

        // Cancel pending probe or passive wait for this task (release probe lock & reservation!).
        pendingPassiveWaits.remove(task.taskId);
        List<ActionId> probesToCancel = new ArrayList<ActionId>();
        for (PendingProbeAttempt waiter : pendingProbes.values()) {
            if (waiter.task.taskId.equals(task.taskId)) {
                probesToCancel.add(waiter.probeActionId);
            }
        }
        for (ActionId probeId : probesToCancel) {
            PendingProbeAttempt removed = pendingProbes.remove(probeId);
            if (removed != null) {
                removed.wokenUp = true;
                lockManager.release(removed.probeLockHandle);
                safeReleaseDiagnosticsReservation(removed.probeActionId);
            }
        }

        lockManager.releaseAllForTask(task.taskId);
    }

    private void cancelAllPendingProbesAndPassiveWaits() {
        pendingPassiveWaits.clear();
        List<PendingProbeAttempt> snapshot = new ArrayList<PendingProbeAttempt>(pendingProbes.values());
        pendingProbes.clear();
        for (PendingProbeAttempt waiter : snapshot) {
            waiter.wokenUp = true;
            lockManager.release(waiter.probeLockHandle);
            safeReleaseDiagnosticsReservation(waiter.probeActionId);
        }
    }

    private void finishTaskTerminal(ManagedTask task, TaskState terminalState, String reasonCode, String summary) {
        if (task.state.isTerminal()) {
            return;
        }
        task.state = terminalState;
        task.generationRevoked = true;
        task.terminalReasonCode = reasonCode;
        task.updatedAtMonotonicNanos = clock.monotonicNanos();
        revokeControl(task, reasonCode == null ? terminalState.name() : reasonCode, false);
        lockManager.releaseAllForTask(task.taskId);
        tasks.remove(task.taskId);
        terminalTasks.put(task.taskId, task.snapshot());
        if (task.lastGateDecision != null) terminalDecisions.put(task.taskId, task.lastGateDecision);

        recordLifecycleEvent(
            task,
            "TASK_" + terminalState.name(),
            summary == null ? terminalState.name() : summary);
        safeCloseTaskArchive(task.taskId, terminalState, reasonCode == null ? "" : reasonCode, summary);
    }

    private void raiseRestrictions(PendingAtomicAttempt pending, String reason, String observed, long now) {
        ActionRequest request = pending.request;
        TargetRef target = request.targetRef();
        WorldKey world = pending.task.worldKey;
        Map<ResourceKey, ResourceKey> bindings = pending.scope.lockBindings();
        Set<ResourceKey> effects = new LinkedHashSet<>(pending.scope.possibleEffects());
        String expected = "核对 " + request.actionKind().name();
        if (ResourceLockManager.quickTransfer(request)) {
            // A quick move has one net effect. Review both ends together, but block each possible
            // destination independently at G03, even for a request targeting a different container.
            ResourceKey source = bindings.get(target.resourceKey());
            Set<ResourceKey> transfer = new LinkedHashSet<>();
            transfer.add(source);
            for (int i = 0; i < 36; i++) {
                transfer.add(bindings.get(ResourceLockManager.playerSlot(i)));
            }
            restrictionRegistry.addGroup(world, new UnresolvedRestriction(source, request.taskId(),
                request.actionId(), reason, expected + " 来源与背包 0–35 格", observed,
                target.dimensionId(), target.position(), now), transfer);
            effects.removeAll(transfer);
        }
        for (ResourceKey key : effects) {
            restrictionRegistry.addRestriction(world, new UnresolvedRestriction(key, request.taskId(),
                request.actionId(), reason, expected + " " + key, observed, target.dimensionId(), target.position(), now));
        }
        protectArchive(request.taskId(), true);
    }

    private Set<ResourceKey> resolveAffectedResources(MotorExecutionReport report, AtomicResourceScope scope) {
        // The motor currently cannot supply negative evidence per resource. Omission is not proof.
        if (report.state() == ActionOutcomeState.UNKNOWN || report.affectedResources().isEmpty()) {
            return scope.possibleEffects();
        }
        Set<ResourceKey> canonical = new LinkedHashSet<>();
        for (ResourceKey key : report.affectedResources()) {
            canonical.add(scope.lockBindings().getOrDefault(key, key));
        }
        return Collections.unmodifiableSet(canonical);
    }

    private void protectArchive(TaskId taskId, boolean protectedNow) {
        try {
            diagnosticsSink.markTaskUnresolvedFault(taskId, protectedNow);
        } catch (RuntimeException | LinkageError failure) {
            recordGlobalEventWithDetails(DiagCategory.DIAGNOSTICS_HEALTH, DiagSeverity.ERROR,
                "ARCHIVE_PROTECTION_FAILED", "未决任务归档保护更新失败 " + failure.getClass().getSimpleName(),
                Collections.singletonMap("taskId", taskId.value()));
        }
    }

    private boolean isPluginRegistered(String pluginId) {
        return pluginLookup != null && pluginLookup.isPluginRegistered(pluginId);
    }

    private static boolean isFatalToTask(String reasonCode) {
        return "EMERGENCY_STOPPED".equals(reasonCode)
            || "SESSION_STALE".equals(reasonCode)
            || "TASK_REVOKED".equals(reasonCode)
            || "PLUGIN_UNREGISTERED".equals(reasonCode);
    }

    private static String stepRefreshKey(TaskGeneration generation, StepId stepId) {
        return generation.value() + ":" + stepId.value();
    }

    private void safeReleaseSimulatedInputs(String reason) {
        try {
            motorService.releaseAllSimulatedInputs(reason);
        } catch (RuntimeException | LinkageError failure) {
            recordGlobalEvent(DiagCategory.UNCAUGHT_ERROR, DiagSeverity.ERROR,
                "INPUT_RELEASE_FAILED", "释放模拟输入失败 " + failure.getClass().getSimpleName());
        }
    }

    private void safeReleaseDiagnosticsReservation(ActionId actionId) {
        try {
            diagnosticsSink.releaseUnusedReservation(actionId);
        } catch (RuntimeException ignored) {
            // Best-effort cleanup.
        }
    }

    private void safeOpenTaskArchive(
        TaskId taskId,
        SessionId sessionId,
        String pluginId,
        String title,
        long epochMillis) {
        try {
            diagnosticsSink.openTaskArchive(taskId, sessionId, pluginId, title, epochMillis);
        } catch (RuntimeException ignored) {
            // Diagnostics failure must not crash task submission.
        }
    }

    private void safeCloseTaskArchive(
        TaskId taskId,
        TaskState terminalState,
        String rootCauseCode,
        String summaryText) {
        try {
            diagnosticsSink.closeTaskArchive(
                taskId,
                terminalState,
                rootCauseCode,
                summaryText == null ? "" : summaryText,
                clock.epochMillis());
        } catch (RuntimeException ignored) {
            // Diagnostics failure must never block task termination or emergency stop.
        }
    }

    private void recordLifecycleEvent(ManagedTask task, String reasonCode, String message) {
        try {
            long seq = idGenerator.nextEventSequence();
            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("pluginId", task.pluginId);
            details.put("taskState", task.state.name());
            diagnosticsSink.record(DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                DiagCategory.TASK_LIFECYCLE,
                DiagSeverity.INFO)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .sessionId(task.sessionId)
                .dimensionId(task.dimensionId)
                .taskId(task.taskId)
                .taskGeneration(task.generation)
                .stepId(task.currentStepId)
                .reasonCode(reasonCode)
                .message(message)
                .details(details)
                .build());
        } catch (RuntimeException ignored) {
            // Diagnostics failure must never block runtime state transitions.
        }
    }

    private void recordActionTrace(ManagedTask task, ActionId actionId, String reasonCode, String message) {
        try {
            long seq = idGenerator.nextEventSequence();
            DiagnosticsEvent.Builder builder = DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                DiagCategory.ACTION_TRACE,
                DiagSeverity.INFO)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .actionId(actionId)
                .reasonCode(reasonCode)
                .message(message);
            if (task != null) {
                builder.sessionId(task.sessionId)
                    .dimensionId(task.dimensionId)
                    .taskId(task.taskId)
                    .taskGeneration(task.generation)
                    .stepId(task.currentStepId);
            } else {
                sessionManager.currentSessionId().ifPresent(builder::sessionId);
                sessionManager.currentDimensionId().ifPresent(builder::dimensionId);
            }
            diagnosticsSink.record(builder.build());
        } catch (RuntimeException ignored) {
            // Best-effort diagnostics logging.
        }
    }

    private void recordPerceptionEvent(ManagedTask task, ActionId actionId, String reasonCode, String message) {
        try {
            long seq = idGenerator.nextEventSequence();
            DiagnosticsEvent.Builder builder = DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                DiagCategory.PERCEPTION_EVENT,
                DiagSeverity.INFO)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .actionId(actionId)
                .reasonCode(reasonCode)
                .message(message);
            if (task != null) {
                builder.sessionId(task.sessionId)
                    .dimensionId(task.dimensionId)
                    .taskId(task.taskId)
                    .taskGeneration(task.generation)
                    .stepId(task.currentStepId);
            }
            diagnosticsSink.record(builder.build());
        } catch (RuntimeException ignored) {
            // Best-effort diagnostics logging.
        }
    }

    private void recordLeaseReportEvent(ControlLeaseReport report) {
        try {
            long seq = idGenerator.nextEventSequence();
            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("leaseId", report.leaseId());
            details.put("leaseState", report.state().name());
            details.put("actionKind", report.actionKind().name());
            report.heightDelta().ifPresent(delta -> details.put("heightDelta", String.valueOf(delta)));
            report.closestPosition().ifPresent(pos -> details.put("closestPosition", pos.toString()));
            if (!report.faceObstructions().isEmpty()) {
                details.put("faceObstructions", report.faceObstructions().toString());
            }
            DiagnosticsEvent.Builder builder = DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                DiagCategory.NAV_TRACE,
                report.state() == ControlLeaseState.BLOCKED ? DiagSeverity.WARN : DiagSeverity.INFO)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .taskId(report.taskId())
                .taskGeneration(report.generation())
                .reasonCode(report.reasonCode().isEmpty() ? report.state().name() : report.reasonCode())
                .message(report.message())
                .details(details);
            sessionManager.currentSessionId().ifPresent(builder::sessionId);
            sessionManager.currentDimensionId().ifPresent(builder::dimensionId);
            diagnosticsSink.record(builder.build());
        } catch (RuntimeException ignored) {
            // Best-effort diagnostics logging.
        }
    }

    void recordPluginEvent(String pluginId, DiagnosticsEvent event) {
        requireClientThread();
        Objects.requireNonNull(event, "event");
        SessionId session = sessionManager.currentSessionId().orElse(null);
        DimensionId dimension = sessionManager.currentDimensionId().orElse(null);
        ManagedTask task = event.taskId().map(tasks::get).orElse(null);
        boolean ownsTask = task == null
            ? !event.taskId().isPresent() && !event.taskGeneration().isPresent() && !event.stepId().isPresent()
            : task.pluginId.equals(pluginId) && task.sessionId.equals(session) && !task.generationRevoked
                && task.generation.equals(event.taskGeneration().orElse(task.generation))
                && (!event.stepId().isPresent() || event.stepId().get().equals(task.currentStepId));
        // A plugin cannot consume action reservations, impersonate G01-G07 or write another task's log.
        if (session == null || !session.equals(event.sessionId().orElse(session))
            || !Objects.equals(dimension, event.dimensionId().orElse(dimension))
            || event.actionId().isPresent()
            || (event.category() != DiagCategory.UI_ACTION && event.category() != DiagCategory.ACTION_TRACE
                && event.category() != DiagCategory.UNCAUGHT_ERROR)
            || !ownsTask) {
            recordPluginDenial(pluginId, "PLUGIN_EVENT_DENIED", "事件身份或类别不属于当前插件");
            throw new SecurityException("PLUGIN_EVENT_DENIED");
        }

        long seq = idGenerator.nextEventSequence();
        Map<String, String> details = new LinkedHashMap<>(event.details());
        details.put("pluginId", pluginId);
        DiagnosticsEvent.Builder copy = DiagnosticsEvent.builder(
            idGenerator.nextEventId(seq), "plugin." + pluginId, event.category(), event.severity())
            .sequenceNumber(seq).epochMillis(clock.epochMillis()).monotonicNanos(clock.monotonicNanos())
            .clientTick(clock.clientTick()).sessionId(session).dimensionId(dimension)
            .reasonCode(event.reasonCode()).message(event.message()).details(details);
        if (task != null) {
            copy.taskId(task.taskId).taskGeneration(task.generation).stepId(task.currentStepId);
        }
        diagnosticsSink.record(copy.build());
    }

    void recordPluginDenial(String pluginId, String code, String operation) {
        requireClientThread();
        recordSimpleGateReject(GateId.G01, code, operation, null, null, pluginId);
    }

    private void recordSimpleGateReject(
        GateId gateId,
        String reasonCode,
        String message,
        TaskId taskId,
        TaskGeneration generation,
        String pluginId) {
        try {
            long seq = idGenerator.nextEventSequence();
            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("gateId", gateId.name());
            details.put("pluginId", pluginId);
            DiagnosticsEvent.Builder builder = DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                DiagCategory.GATE_REJECT,
                DiagSeverity.WARN)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .taskId(taskId)
                .taskGeneration(generation)
                .reasonCode(reasonCode)
                .message(message)
                .details(details);
            sessionManager.currentSessionId().ifPresent(builder::sessionId);
            sessionManager.currentDimensionId().ifPresent(builder::dimensionId);
            diagnosticsSink.record(builder.build());
        } catch (RuntimeException ignored) {
            // Diagnostics failure must not break gate rejection.
        }
    }

    private void recordTaskUncaughtError(ManagedTask task, String reasonCode, Throwable ex) {
        try {
            long seq = idGenerator.nextEventSequence();
            Map<String, String> details = new LinkedHashMap<String, String>();
            RuntimeFaults.describe(details, ex);
            diagnosticsSink.record(DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                DiagCategory.UNCAUGHT_ERROR,
                DiagSeverity.ERROR)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .sessionId(task.sessionId)
                .dimensionId(task.dimensionId)
                .taskId(task.taskId)
                .taskGeneration(task.generation)
                .stepId(task.currentStepId)
                .reasonCode(reasonCode)
                .message(ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage())
                .details(details)
                .build());
        } catch (RuntimeException ignored) {
            // Best-effort diagnostics logging.
        }
    }

    private void recordGlobalEvent(DiagCategory category, DiagSeverity severity, String reasonCode, String message) {
        recordGlobalEventWithDetails(category, severity, reasonCode, message, Collections.<String, String>emptyMap());
    }

    private void recordGlobalEventWithDetails(
        DiagCategory category,
        DiagSeverity severity,
        String reasonCode,
        String message,
        Map<String, String> details) {
        try {
            long seq = idGenerator.nextEventSequence();
            DiagnosticsEvent.Builder builder = DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                category,
                severity)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .reasonCode(reasonCode)
                .message(message)
                .details(details);
            sessionManager.currentSessionId().ifPresent(builder::sessionId);
            sessionManager.currentDimensionId().ifPresent(builder::dimensionId);
            diagnosticsSink.record(builder.build());
        } catch (RuntimeException ignored) {
            // Diagnostics failure must NEVER block emergency stop, reset, or takeover cleanup.
        }
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    private final class KernelGateContext implements GatePipeline.RuntimeGateContext {

        @Override
        public boolean isEmergencyStopped() {
            return RuntimeTaskKernel.this.isEmergencyStopped();
        }

        @Override
        public Optional<SessionId> activeSessionId() {
            return sessionManager.currentSessionId();
        }

        @Override
        public Optional<DimensionId> activeDimensionId() {
            return sessionManager.currentDimensionId();
        }

        @Override
        public Optional<WorldKey> activeWorldKey() {
            return sessionManager.currentWorldKey();
        }

        @Override
        public boolean isPluginRegistered(String pluginId) {
            return RuntimeTaskKernel.this.isPluginRegistered(pluginId);
        }

        @Override
        public boolean isTaskGenerationActiveForGate(
            TaskId taskId,
            TaskGeneration generation,
            boolean isDerivedProbe) {
            ManagedTask task = tasks.get(taskId);
            if (task == null || task.generationRevoked || !task.generation.equals(generation)) {
                return false;
            }
            return task.state == (isDerivedProbe ? TaskState.WAITING : TaskState.RUNNING);
        }

        @Override
        public boolean canAutoRefreshStep(TaskId taskId, TaskGeneration generation, StepId stepId) {
            ManagedTask task = tasks.get(taskId);
            if (task == null) {
                return false;
            }
            Integer count = task.stepRefreshCounts.get(stepRefreshKey(generation, stepId));
            return count == null || count.intValue() < 1;
        }
    }

    private final class KernelAuthorizationView implements RuntimePermitIssuer.RuntimeAuthorizationView {

        @Override
        public Optional<SessionId> activeSessionId() {
            return sessionManager.currentSessionId();
        }

        @Override
        public boolean isEmergencyStopped() {
            return RuntimeTaskKernel.this.isEmergencyStopped();
        }

        @Override
        public boolean isTaskGenerationValid(TaskId taskId, TaskGeneration generation) {
            ManagedTask task = tasks.get(taskId);
            return task != null
                && !task.state.isTerminal()
                && !task.generationRevoked
                && task.generation.equals(generation);
        }

        @Override
        public boolean isLeaseConditionStillValid(ControlLease lease, AccessCapability requiredCapability) {
            ManagedTask task = tasks.get(lease.taskId());
            if (task == null || !isPluginRegistered(task.pluginId)) {
                return false;
            }
            TargetRef target = lease.targetRef();
            Optional<TargetRef> resolved = perception.resolveTarget(
                target.dimensionId(),
                target.position(),
                target.endpointId().orElse(null));
            if (!resolved.isPresent() || !target.equals(resolved.get())) {
                return false;
            }
            SpatialAccessDecision access = perception.evaluateSpatialAccess(target, requiredCapability);
            return access != null && access.allowed() && access.capability() == requiredCapability;
        }

        @Override
        public void onLeaseRevoked(ControlLease lease, String reason) {
            ActiveLeaseAttempt attempt = activeLeases.remove(lease.leaseId());
            if (attempt == null) {
                return;
            }
            lockManager.release(attempt.lockHandle);
            safeReleaseDiagnosticsReservation(attempt.actionId);
            if (lease.leaseId().equals(attempt.task.activeLeaseId)) {
                attempt.task.activeLeaseId = null;
            }
            if (!attempt.task.state.isTerminal()
                && !attempt.task.generationRevoked
                && attempt.task.generation.equals(attempt.generation)) {
                long now = clock.monotonicNanos();
                attempt.task.lastOutcome = new ActionOutcome(
                    attempt.actionId,
                    ActionOutcomeState.REJECTED,
                    reason,
                    "Continuous control lease revoked: " + reason,
                    0L,
                    attempt.canonicalResources,
                    now);
                attempt.task.updatedAtMonotonicNanos = now;
            }
        }
    }

    private static final class ManagedTask {

        private final FlowTask flowTask;
        private final TaskId taskId;
        private final String pluginId;
        private final String title;
        private final SessionId sessionId;
        private final DimensionId dimensionId;
        private final WorldKey worldKey;
        private final Map<String, Integer> stepRefreshCounts = new LinkedHashMap<String, Integer>();

        private TaskGeneration generation = TaskGeneration.INITIAL;
        private boolean generationRevoked;
        private boolean playerPaused;
        private boolean controlRevoked;
        private TaskState state = TaskState.QUEUED;
        private OptionalLong passiveDeadline = OptionalLong.empty();
        private StepId currentStepId;
        private String terminalReasonCode;
        private ActionOutcome lastOutcome;
        private GateDecision lastGateDecision;
        private ActionId inFlightAtomicActionId;
        private String activeLeaseId;
        private long updatedAtMonotonicNanos;

        private ManagedTask(
            FlowTask flowTask,
            TaskId taskId,
            String pluginId,
            String title,
            SessionId sessionId,
            DimensionId dimensionId,
            WorldKey worldKey,
            long nowMonotonicNanos) {
            this.flowTask = flowTask;
            this.taskId = taskId;
            this.pluginId = pluginId;
            this.title = title;
            this.sessionId = sessionId;
            this.dimensionId = dimensionId;
            this.worldKey = worldKey;
            this.updatedAtMonotonicNanos = nowMonotonicNanos;
        }

        private TaskSnapshot snapshot() {
            return new TaskSnapshot(
                taskId,
                generation,
                pluginId,
                state,
                title,
                currentStepId,
                terminalReasonCode,
                updatedAtMonotonicNanos);
        }
    }

    private static final class PendingAtomicAttempt {

        private final ManagedTask task;
        private final TaskGeneration generation;
        private final ActionRequest request;
        private final ResourceLockHandle lockHandle;
        private final AtomicResourceScope scope;

        private PendingAtomicAttempt(
            ManagedTask task,
            TaskGeneration generation,
            ActionRequest request,
            ResourceLockHandle lockHandle,
            AtomicResourceScope scope) {
            this.task = task;
            this.generation = generation;
            this.request = request;
            this.lockHandle = lockHandle;
            this.scope = scope;
        }
    }

    private static final class ActiveLeaseAttempt {

        private final ManagedTask task;
        private final TaskGeneration generation;
        private final ActionId actionId;
        private final ControlLease lease;
        private final ResourceLockHandle lockHandle;
        private final Set<ResourceKey> canonicalResources;

        private ActiveLeaseAttempt(
            ManagedTask task,
            TaskGeneration generation,
            ActionId actionId,
            ControlLease lease,
            ResourceLockHandle lockHandle,
            Set<ResourceKey> canonicalResources) {
            this.task = task;
            this.generation = generation;
            this.actionId = actionId;
            this.lease = lease;
            this.lockHandle = lockHandle;
            this.canonicalResources = canonicalResources;
        }
    }

    private static final class PendingProbeAttempt {

        private final ManagedTask task;
        private final TaskGeneration generation;
        private final ActionRequest originalRequest;
        private final ActionId probeActionId;
        private final ResourceLockHandle probeLockHandle;
        private final long timeoutAtNanos;
        private boolean wokenUp;

        private PendingProbeAttempt(
            ManagedTask task,
            TaskGeneration generation,
            ActionRequest originalRequest,
            ActionId probeActionId,
            ResourceLockHandle probeLockHandle,
            long timeoutAtNanos) {
            this.task = task;
            this.generation = generation;
            this.originalRequest = originalRequest;
            this.probeActionId = probeActionId;
            this.probeLockHandle = probeLockHandle;
            this.timeoutAtNanos = timeoutAtNanos;
        }
    }

    private static final class PassiveWaitAttempt {

        private final ManagedTask task;
        private final TaskGeneration generation;
        private final ActionRequest originalRequest;
        private final long timeoutAtNanos;

        private PassiveWaitAttempt(
            ManagedTask task,
            TaskGeneration generation,
            ActionRequest originalRequest,
            long timeoutAtNanos) {
            this.task = task;
            this.generation = generation;
            this.originalRequest = originalRequest;
            this.timeoutAtNanos = timeoutAtNanos;
        }
    }

    private static final class DefaultTaskExecutionView implements TaskExecutionView {

        private final SessionId sessionId;
        private final TaskGeneration generation;
        private final WorldPerception perception;
        private final ActionOutcome lastOutcome;
        private final long nowMonotonicNanos;
        private final Optional<VerifiedWindow> window;

        private DefaultTaskExecutionView(
            SessionId sessionId,
            TaskGeneration generation,
            WorldPerception perception,
            ActionOutcome lastOutcome,
            long nowMonotonicNanos,
            Optional<VerifiedWindow> window) {
            this.window = window;
            this.sessionId = sessionId;
            this.generation = generation;
            this.perception = perception;
            this.lastOutcome = lastOutcome;
            this.nowMonotonicNanos = nowMonotonicNanos;
        }

        @Override
        public SessionId sessionId() {
            return sessionId;
        }

        @Override
        public TaskGeneration generation() {
            return generation;
        }

        @Override
        public WorldPerception perception() {
            return perception;
        }

        @Override
        public Optional<ActionOutcome> lastOutcome() {
            return Optional.ofNullable(lastOutcome);
        }

        @Override
        public Optional<VerifiedWindow> verifiedWindow() {
            return window;
        }

        @Override
        public long nowMonotonicNanos() {
            return nowMonotonicNanos;
        }
    }
}
