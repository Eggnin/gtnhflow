package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

import com.gtnhflow.api.internal.motor.ControlLeaseReport;
import com.gtnhflow.api.internal.motor.ControlLeaseState;
import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.internal.motor.MotorReportListener;
import com.gtnhflow.api.internal.motor.MotorService;
import com.gtnhflow.api.internal.permit.ActionPermit;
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
 * auto-refresh probe derivation and single wakeup, emergency stop / player takeover / reset,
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
    private final Map<ActionId, PendingAtomicAttempt> pendingAtomics =
        new LinkedHashMap<ActionId, PendingAtomicAttempt>();
    private final Set<ActionId> settledActionIds = new LinkedHashSet<ActionId>();
    private final Map<String, ActiveLeaseAttempt> activeLeases =
        new LinkedHashMap<String, ActiveLeaseAttempt>();
    private final Map<ActionId, PendingProbeAttempt> pendingProbes =
        new LinkedHashMap<ActionId, PendingProbeAttempt>();
    private final Map<TaskId, PassiveWaitAttempt> pendingPassiveWaits =
        new LinkedHashMap<TaskId, PassiveWaitAttempt>();

    private boolean emergencyStopped;
    private boolean playerTakeoverActive;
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
            cancelTaskInternal(taskId, "PLUGIN_UNREGISTERED", true);
        }
    }

    @Override
    public TaskSnapshot submitTask(FlowTask task) {
        return submitTask(task, null, null);
    }

    TaskSnapshot submitTask(FlowTask task, String callerPlugin, BooleanSupplier registrationActive) {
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
        if (tasks.containsKey(taskId)) {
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
        Objects.requireNonNull(taskId, "taskId");
        ManagedTask managed = tasks.get(taskId);
        return managed == null ? Optional.<TaskSnapshot>empty() : Optional.of(managed.snapshot());
    }

    @Override
    public List<TaskSnapshot> activeTasks() {
        List<TaskSnapshot> active = new ArrayList<TaskSnapshot>();
        for (ManagedTask task : tasks.values()) {
            if (!task.state.isTerminal()) {
                active.add(task.snapshot());
            }
        }
        return Collections.unmodifiableList(active);
    }

    @Override
    public void pauseTask(TaskId taskId, String reason) {
        Objects.requireNonNull(taskId, "taskId");
        ManagedTask task = tasks.get(taskId);
        if (task == null || task.state.isTerminal() || task.state == TaskState.PAUSED) {
            return;
        }
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "TASK_PAUSED" : reason.trim();

        // Revoke current generation first, then cancel in-flight leases/probes and release locks.
        task.generationRevoked = true;
        revokeInFlightExecutionForTask(task, effectiveReason, true);
        task.state = TaskState.PAUSED;
        task.updatedAtMonotonicNanos = clock.monotonicNanos();
        recordLifecycleEvent(task, "TASK_PAUSED", effectiveReason);
    }

    @Override
    public void resumeTask(TaskId taskId) {
        Objects.requireNonNull(taskId, "taskId");
        ManagedTask task = tasks.get(taskId);
        if (task == null || (task.state != TaskState.PAUSED && task.state != TaskState.RECONCILING)) {
            return;
        }
        if (emergencyStopped) {
            recordSimpleGateReject(
                GateId.G01,
                "EMERGENCY_STOPPED",
                "Cannot resume task while emergency stop is active",
                taskId,
                task.generation,
                task.pluginId);
            return;
        }
        if (playerTakeoverActive) {
            recordSimpleGateReject(
                GateId.G01,
                "PLAYER_TAKEOVER",
                "Cannot resume task while player takeover is active",
                taskId,
                task.generation,
                task.pluginId);
            return;
        }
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
            cancelTaskInternal(taskId, "PLUGIN_UNREGISTERED", true);
            return;
        }
        if (task.state == TaskState.RECONCILING
            && restrictionRegistry.hasRestrictionsForTask(task.worldKey, taskId)) {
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
        task.generationRevoked = false;
        task.state = TaskState.RUNNING;
        task.updatedAtMonotonicNanos = clock.monotonicNanos();
        recordLifecycleEvent(task, "TASK_RESUMED", "Resumed with generation " + task.generation.value());
    }

    @Override
    public void cancelTask(TaskId taskId, String reason) {
        Objects.requireNonNull(taskId, "taskId");
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "TASK_CANCELLED" : reason.trim();
        cancelTaskInternal(taskId, effectiveReason, true);
    }

    @Override
    public void triggerEmergencyStop(String reason) {
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "EMERGENCY_STOPPED" : reason.trim();

        // 1. Latch emergency stop and immediately revoke all leases & simulated inputs (never depends on diagnostics).
        emergencyStopped = true;
        permitIssuer.revokeAll(effectiveReason);

        // 2. Revoke all active tasks, preserve reconciliation for PENDING actions, release locks.
        List<ManagedTask> snapshot = new ArrayList<ManagedTask>(tasks.values());
        for (ManagedTask task : snapshot) {
            if (!task.state.isTerminal()) {
                terminateTaskOnGlobalStop(task, "EMERGENCY_STOPPED", effectiveReason);
            }
        }

        // 3. Ensure zero leaked locks or waiting probes remain.
        cancelAllPendingProbesAndPassiveWaits(effectiveReason);
        lockManager.releaseAll();

        // 4. Best-effort diagnostics record (never blocks stop).
        recordGlobalEvent(DiagCategory.TASK_LIFECYCLE, DiagSeverity.CRITICAL, "EMERGENCY_STOPPED", effectiveReason);
    }

    @Override
    public boolean isEmergencyStopped() {
        return emergencyStopped;
    }

    @Override
    public boolean resetEmergencyStop(String confirmationNote) {
        if (!emergencyStopped) {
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

    /**
     * Triggered when player manual movement/input takeover is detected (R01).
     * Immediately revokes active leases, releases simulated inputs, raises restrictions for
     * in-flight {@code PENDING} actions, and terminates active tasks without auto-resume.
     */
    public void triggerPlayerTakeover(String reason) {
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "PLAYER_TAKEOVER" : reason.trim();
        playerTakeoverActive = true;
        permitIssuer.revokeAll(effectiveReason);

        List<ManagedTask> snapshot = new ArrayList<ManagedTask>(tasks.values());
        for (ManagedTask task : snapshot) {
            if (!task.state.isTerminal()) {
                terminateTaskOnGlobalStop(task, "PLAYER_TAKEOVER", effectiveReason);
            }
        }

        cancelAllPendingProbesAndPassiveWaits(effectiveReason);
        lockManager.releaseAll();
        recordGlobalEvent(DiagCategory.TASK_LIFECYCLE, DiagSeverity.WARN, "PLAYER_TAKEOVER", effectiveReason);
    }

    public void clearPlayerTakeover() {
        if (playerTakeoverActive) {
            playerTakeoverActive = false;
            recordGlobalEvent(
                DiagCategory.TASK_LIFECYCLE,
                DiagSeverity.INFO,
                "PLAYER_TAKEOVER_CLEARED",
                "Player manual takeover flag cleared");
        }
    }

    public boolean isPlayerTakeoverActive() {
        return playerTakeoverActive;
    }

    @Override
    public List<UnresolvedRestriction> unresolvedRestrictions() {
        return restrictionRegistry.listRestrictions(sessionManager.currentWorldKey().orElse(null));
    }

    @Override
    public boolean reconcileAndClearRestriction(ResourceKey resourceKey, String confirmationNote) {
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
        return gatePipeline.preview(request, pluginChecks, gateContext);
    }

    public Optional<GateDecision> lastGateDecision(TaskId taskId) {
        ManagedTask task = tasks.get(Objects.requireNonNull(taskId, "taskId"));
        return task == null ? Optional.<GateDecision>empty() : Optional.ofNullable(task.lastGateDecision);
    }

    /**
     * Advances the runtime kernel by one client main-thread tick: checks lease expiry, probe
     * timeouts, passive refresh wakeups, and dispatches runnable tasks through G01-G07.
     */
    public void onClientTick() {
        onClientTick(true);
    }

    public void onClientTick(boolean allowDispatch) {
        dispatchAllowed = allowDispatch;
        long now = clock.monotonicNanos();

        // Stop input before motor ticks. Revocation can synchronously deliver reports.
        if (!allowDispatch && !activeLeases.isEmpty()) {
            for (ActiveLeaseAttempt lease : new ArrayList<>(activeLeases.values())) {
                pauseTask(lease.task.taskId, "UI_DISPATCH_PAUSED");
            }
        }

        // 1. Expire overdue continuous control leases and stop simulated inputs immediately (A02).
        // PermitIssuer notifies onLeaseRevoked synchronously to release locks, reservations, and task state.
        permitIssuer.expireOverdueLeases(now);

        // 2. Check active probe timeouts (A05).
        checkPendingProbeTimeouts(now);
        if (!allowDispatch && !pendingProbes.isEmpty()) {
            for (PendingProbeAttempt probe : new ArrayList<>(pendingProbes.values())) {
                pauseTask(probe.task.taskId, "UI_DISPATCH_PAUSED");
            }
        }

        // 3. Check passive crosshair telemetry waits (A03/A05).
        checkPassiveWaits(now);

        // 4. Advance MotorService and ActiveProbePort ticks.
        motorService.onClientTick(now);
        activeProbePort.onClientTick(now);

        if (!allowDispatch) {
            return;
        }

        // 5. Schedule runnable tasks (QUEUED or idle RUNNING).
        List<ManagedTask> snapshot = new ArrayList<ManagedTask>(tasks.values());
        for (ManagedTask task : snapshot) {
            if (task.state != TaskState.QUEUED && task.state != TaskState.RUNNING) {
                continue;
            }
            if (task.generationRevoked) {
                continue;
            }
            if (task.inFlightAtomicActionId != null || task.activeLeaseId != null) {
                continue;
            }
            stepTask(task, now);
        }
    }

    @Override
    public void onAtomicExecutionReport(MotorExecutionReport report) {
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
        lockManager.release(pending.lockHandle);
        safeReleaseDiagnosticsReservation(actionId);

        Set<ResourceKey> affected = resolveAffectedResources(report.affectedResources(), pending.canonicalResources);
        if (report.state() == ActionOutcomeState.UNKNOWN) {
            raiseRestrictionsForResources(
                task.worldKey,
                task.taskId,
                actionId,
                report.reasonCode().isEmpty() ? "OUTCOME_UNKNOWN" : report.reasonCode(),
                "Expected verified effect for " + pending.request.actionKind().name(),
                report.message().isEmpty() ? "Motor reported UNKNOWN outcome" : report.message(),
                pending.request.targetRef().dimensionId(),
                pending.request.targetRef().position(),
                affected,
                report.completedAtMonotonicNanos());
        }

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
            // Do not auto-retry; revoke current generation and move to RECONCILING.
            task.generationRevoked = true;
            task.state = TaskState.RECONCILING;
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
        } catch (RuntimeException ex) {
            recordTaskUncaughtError(pending.task, "WINDOW_LOOKUP_FAILED", ex);
            return null;
        }
    }

    @Override
    public void onControlLeaseReport(ControlLeaseReport report) {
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

        if (report.state() == ControlLeaseState.REVOKED_PLAYER_TAKEOVER) {
            triggerPlayerTakeover(report.reasonCode().isEmpty() ? "PLAYER_TAKEOVER" : report.reasonCode());
            return;
        }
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
            safeReleaseSimulatedInputs(report.reasonCode().isEmpty() ? report.state().name() : report.reasonCode());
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

        if (emergencyStopped
            || playerTakeoverActive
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
        wakeAndRecheckFromG01(task, waiter.originalRequest, now);
    }

    private void stepTask(ManagedTask task, long now) {
        if (task.state == TaskState.QUEUED) {
            task.state = TaskState.RUNNING;
            task.updatedAtMonotonicNanos = now;
        }

        TaskExecutionView view = new DefaultTaskExecutionView(
            task.sessionId,
            task.generation,
            perception,
            task.lastOutcome,
            now);

        Optional<ActionRequest> nextOpt;
        try {
            nextOpt = task.flowTask.nextAction(view);
        } catch (RuntimeException ex) {
            recordTaskUncaughtError(task, "TASK_NEXT_ACTION_EXCEPTION", ex);
            finishTaskTerminal(task, TaskState.FAILED, "TASK_EXCEPTION", ex.getMessage());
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
            } else {
                finishTaskTerminal(task, TaskState.SUCCEEDED, null, "Task completed successfully");
            }
            return;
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
                canonicalResources);
            pendingAtomics.put(request.actionId(), attempt);
            task.inFlightAtomicActionId = request.actionId();

            MotorExecutionReport immediate;
            try {
                immediate = motorService.executeAtomic(permit);
            } catch (RuntimeException ex) {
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
        } catch (RuntimeException ex) {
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
        } catch (RuntimeException ex) {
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
        // Probe callbacks can arrive during revocation, outside the runnable-task loop.
        if (!dispatchAllowed) {
            pauseTask(task.taskId, "UI_DISPATCH_PAUSED");
            return;
        }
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
            if (emergencyStopped
                || playerTakeoverActive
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
            if (!dispatchAllowed) {
                pauseTask(task.taskId, "UI_DISPATCH_PAUSED");
                continue;
            }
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
        permitIssuer.revokeAll(effectiveReason);

        List<ManagedTask> snapshot = new ArrayList<ManagedTask>(tasks.values());
        for (ManagedTask task : snapshot) {
            if (!task.state.isTerminal() && task.sessionId.equals(previousSessionId)) {
                terminateTaskOnGlobalStop(task, "SESSION_STALE", effectiveReason);
            }
        }
        cancelAllPendingProbesAndPassiveWaits(effectiveReason);
        lockManager.releaseAll();
    }

    private void cancelTaskInternal(TaskId taskId, String reason, boolean raiseRestrictionsForPending) {
        ManagedTask task = tasks.get(taskId);
        if (task == null || task.state.isTerminal()) {
            return;
        }
        task.generationRevoked = true;
        revokeInFlightExecutionForTask(task, reason, raiseRestrictionsForPending);
        finishTaskTerminal(task, TaskState.CANCELLED, reason, reason);
    }

    private void terminateTaskOnGlobalStop(ManagedTask task, String terminalCode, String detail) {
        task.generationRevoked = true;
        revokeInFlightExecutionForTask(task, terminalCode, true);
        finishTaskTerminal(task, TaskState.CANCELLED, terminalCode, detail);
    }

    private void revokeInFlightExecutionForTask(
        ManagedTask task,
        String reason,
        boolean raiseRestrictionsForPending) {
        long now = clock.monotonicNanos();
        permitIssuer.revokeAllForTask(task.taskId, reason);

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

        // Detach the interrupted action before cleanup. Late reports belong only in the world log.
        if (task.inFlightAtomicActionId != null) {
            PendingAtomicAttempt pending = pendingAtomics.remove(task.inFlightAtomicActionId);
            if (pending != null) {
                if (raiseRestrictionsForPending) {
                    raiseRestrictionsForResources(
                        task.worldKey,
                        task.taskId,
                        pending.request.actionId(),
                        reason,
                        "In-flight atomic action interrupted while PENDING: " + pending.request.actionKind().name(),
                        "Interrupted by " + reason + "; reconciliation required before reuse",
                        pending.request.targetRef().dimensionId(),
                        pending.request.targetRef().position(),
                        pending.canonicalResources,
                        now);
                }
                lockManager.release(pending.lockHandle);
                safeReleaseDiagnosticsReservation(pending.request.actionId());
            }
            task.inFlightAtomicActionId = null;
        }

        lockManager.releaseAllForTask(task.taskId);
    }

    private void cancelAllPendingProbesAndPassiveWaits(String reason) {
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
        lockManager.releaseAllForTask(task.taskId);

        recordLifecycleEvent(
            task,
            "TASK_" + terminalState.name(),
            summary == null ? terminalState.name() : summary);
        safeCloseTaskArchive(task.taskId, terminalState, reasonCode == null ? "" : reasonCode, summary);
    }

    private void raiseRestrictionsForResources(
        WorldKey worldKey,
        TaskId taskId,
        ActionId actionId,
        String reasonCode,
        String expectedSummary,
        String observedSummary,
        DimensionId dimensionId,
        BlockPos3 position,
        Set<ResourceKey> resources,
        long nowMonotonicNanos) {
        for (ResourceKey resourceKey : resources) {
            UnresolvedRestriction restriction = new UnresolvedRestriction(
                resourceKey,
                taskId,
                actionId,
                reasonCode,
                expectedSummary,
                observedSummary,
                dimensionId,
                position,
                nowMonotonicNanos);
            restrictionRegistry.addRestriction(worldKey, restriction);
        }
    }

    private Set<ResourceKey> resolveAffectedResources(Set<ResourceKey> reported, Set<ResourceKey> fallback) {
        Set<ResourceKey> source = (reported != null && !reported.isEmpty()) ? reported : fallback;
        Set<ResourceKey> canonical = new LinkedHashSet<ResourceKey>();
        for (ResourceKey key : source) {
            canonical.add(lockManager.canonicalize(key));
        }
        return Collections.unmodifiableSet(canonical);
    }

    private boolean isPluginRegistered(String pluginId) {
        return pluginLookup != null && pluginLookup.isPluginRegistered(pluginId);
    }

    private static boolean isFatalToTask(String reasonCode) {
        return "EMERGENCY_STOPPED".equals(reasonCode)
            || "PLAYER_TAKEOVER".equals(reasonCode)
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
        } catch (RuntimeException ignored) {
            // Never allow motor error to interrupt stop/revocation.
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

    void recordPluginDenial(String pluginId, String code, String operation) {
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

    private void recordTaskUncaughtError(ManagedTask task, String reasonCode, RuntimeException ex) {
        try {
            long seq = idGenerator.nextEventSequence();
            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("exceptionType", ex.getClass().getName());
            details.put("exceptionMessage", ex.getMessage() == null ? "" : ex.getMessage());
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
            return emergencyStopped;
        }

        @Override
        public boolean isPlayerTakeoverActive() {
            return playerTakeoverActive;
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
            return emergencyStopped;
        }

        @Override
        public boolean isPlayerTakeoverActive() {
            return playerTakeoverActive;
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
        private TaskState state = TaskState.QUEUED;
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
        private final Set<ResourceKey> canonicalResources;

        private PendingAtomicAttempt(
            ManagedTask task,
            TaskGeneration generation,
            ActionRequest request,
            ResourceLockHandle lockHandle,
            Set<ResourceKey> canonicalResources) {
            this.task = task;
            this.generation = generation;
            this.request = request;
            this.lockHandle = lockHandle;
            this.canonicalResources = canonicalResources;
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

        private DefaultTaskExecutionView(
            SessionId sessionId,
            TaskGeneration generation,
            WorldPerception perception,
            ActionOutcome lastOutcome,
            long nowMonotonicNanos) {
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
        public long nowMonotonicNanos() {
            return nowMonotonicNanos;
        }
    }
}
