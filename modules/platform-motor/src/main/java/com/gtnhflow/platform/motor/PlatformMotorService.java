package com.gtnhflow.platform.motor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.ContainerWindowHook;
import com.gtnhflow.api.internal.hook.WindowItemCounts;
import com.gtnhflow.api.internal.motor.ControlLeaseReport;
import com.gtnhflow.api.internal.motor.ControlLeaseState;
import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.internal.motor.MotorPrecheckResult;
import com.gtnhflow.api.internal.motor.MotorReportListener;
import com.gtnhflow.api.internal.motor.MotorService;
import com.gtnhflow.api.internal.motor.MotorTaskRevocation;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.permit.LeaseRenewalStatus;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.ExecutionMode;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.VerifiedWindow;
import com.gtnhflow.api.publicapi.service.SessionLifecycleListener;
import com.gtnhflow.platform.motor.container.AtomicExecutionCoordinator;
import com.gtnhflow.platform.motor.container.AppliedWindowSync;
import com.gtnhflow.platform.motor.container.ProtocolAdapter;
import com.gtnhflow.platform.motor.nav.ContinuousLeaseController;
import com.gtnhflow.platform.motor.nav.ReachabilityAnalyzer;

/**
 * Primary {@code platform-motor} service implementing {@link MotorService},
 * {@link ContainerWindowHook}, and {@link SessionLifecycleListener}
 * (specs/platform-motor.md, specs/platform-core.md §2/§4).
 *
 * <p>Executes exclusively on the client main thread, never self-authorizes, never retries business
 * actions on its own, and submits purely factual before/after reports to {@code platform-runtime}.
 */
public final class PlatformMotorService implements MotorService, MotorTaskRevocation,
    ContainerWindowHook, SessionLifecycleListener {

    private final Thread clientThread = Thread.currentThread();
    private final MotorClock clock;
    private final ContinuousLeaseController leaseController;
    private final AtomicExecutionCoordinator atomicCoordinator;
    private final ReachabilityAnalyzer reachabilityAnalyzer;
    private final WindowObserver observations;
    private final AppliedWindowSync applied;

    private MotorReportListener reportListener;
    private SessionId activeSessionId;
    private DimensionId activeDimensionId;

    public PlatformMotorService(
        MotorClock clock,
        MotorPlayerController playerController,
        DiagnosticsSink diagnosticsSink,
        BiFunction<ControlLease, Long, LeaseRenewalStatus> renewLease,
        List<ProtocolAdapter> protocolAdapters) {
        this.clock = Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(playerController, "playerController");
        this.reachabilityAnalyzer = new ReachabilityAnalyzer();
        this.observations = new WindowObserver(clock, diagnosticsSink, playerController.visibleWindows().orElse(null));
        this.leaseController = new ContinuousLeaseController(
            clock,
            playerController,
            reachabilityAnalyzer,
            diagnosticsSink,
            renewLease);
        this.atomicCoordinator = new AtomicExecutionCoordinator(
            clock,
            playerController,
            reachabilityAnalyzer,
            diagnosticsSink,
            protocolAdapters);
        applied = new AppliedWindowSync(playerController, atomicCoordinator);
    }

    public void bindWindowPublisher(AppliedWindowSync.Publisher publisher) {
        requireClientThread();
        applied.bind(Objects.requireNonNull(publisher));
    }

    public ReachabilityAnalyzer reachabilityAnalyzer() {
        return reachabilityAnalyzer;
    }

    @Override
    public void setReportListener(MotorReportListener listener) {
        this.reportListener = listener;
    }

    @Override
    public MotorPrecheckResult evaluateFeasibility(ActionRequest request) {
        requireClientThread();
        Objects.requireNonNull(request, "request");
        if (!isCurrent(request.targetRef())) {
            return new MotorPrecheckResult(false, MotorReasonCodes.SESSION_STALE, "会话或维度已失效", Collections.emptyMap());
        }
        if (leaseController.hasActiveLease()) {
            return new MotorPrecheckResult(false, MotorReasonCodes.LEASE_ACTIVE, "已有连续控制租约", Collections.emptyMap());
        }
        if (request.executionMode() == ExecutionMode.CONTINUOUS_LEASE) {
            if (atomicCoordinator.blocksContinuousControl()) {
                return new MotorPrecheckResult(false, MotorReasonCodes.WINDOW_CONFLICT,
                    "窗口、光标或在途动作尚未释放", Collections.emptyMap());
            }
            return leaseController.evaluateFeasibility(request);
        }
        return atomicCoordinator.evaluateFeasibility(request);
    }

    @Override
    public MotorExecutionReport executeAtomic(ActionPermit permit) {
        requireClientThread();
        Objects.requireNonNull(permit, "permit");
        if (!isCurrent(permit.targetRef()) || !permit.sessionId().equals(activeSessionId)) {
            return new MotorExecutionReport(permit.actionId(), ActionOutcomeState.NOT_SENT,
                MotorReasonCodes.SESSION_STALE, "会话或维度已失效", 0L, null,
                Collections.emptyList(), Collections.emptyList(), Collections.emptySet(), false, clock.monotonicNanos());
        }
        if (leaseController.hasActiveLease()) {
            return new MotorExecutionReport(permit.actionId(), ActionOutcomeState.NOT_SENT,
                MotorReasonCodes.LEASE_ACTIVE, "已有连续控制租约", 0L, null, Collections.emptyList(),
                Collections.emptyList(), Collections.emptySet(), false, clock.monotonicNanos());
        }
        try {
            return atomicCoordinator.executeAtomic(permit);
        } finally {
            applied.releaseIfIdle();
        }
    }

    @Override
    public ControlLeaseReport startOrContinueLease(ControlLease lease) {
        requireClientThread();
        Objects.requireNonNull(lease, "lease");
        if (!isCurrent(lease.targetRef()) || !lease.sessionId().equals(activeSessionId)) {
            return new ControlLeaseReport(lease.leaseId(), lease.taskId(), lease.generation(), lease.actionKind(),
                ControlLeaseState.BLOCKED, MotorReasonCodes.SESSION_STALE, "会话或维度已失效",
                null, null, null, null, Collections.emptyMap(), clock.monotonicNanos());
        }
        if (atomicCoordinator.blocksContinuousControl()) {
            return new ControlLeaseReport(lease.leaseId(), lease.taskId(), lease.generation(), lease.actionKind(),
                ControlLeaseState.BLOCKED, MotorReasonCodes.WINDOW_CONFLICT, "窗口、光标或在途动作尚未释放",
                null, null, null, null, Collections.emptyMap(), clock.monotonicNanos());
        }
        return leaseController.startOrContinueLease(lease);
    }

    private boolean isCurrent(TargetRef target) {
        return target.sessionId().equals(activeSessionId) && target.dimensionId().equals(activeDimensionId);
    }

    private void requireClientThread() {
        if (Thread.currentThread() != clientThread) {
            throw new IllegalStateException("动作与窗口操作只能在客户端主线程执行");
        }
    }

    /** Return only movement and camera control. In-flight window transactions remain bound. */
    public void yieldForPlayerInput() {
        requireClientThread();
        leaseController.yieldForPlayerInput();
    }

    @Override
    public void onClientTick(long nowMonotonicNanos) {
        requireClientThread();
        MotorExecutionReport sync = applied.tick(nowMonotonicNanos);
        if (sync != null) deliverAtomicReport(sync);
        ControlLeaseReport leaseReport = leaseController.onClientTick(nowMonotonicNanos);
        if (leaseReport != null) {
            deliverLeaseReport(leaseReport);
        }
        MotorExecutionReport atomicReport = atomicCoordinator.onClientTick(nowMonotonicNanos);
        applied.releaseIfIdle();
        if (atomicReport != null) {
            deliverAtomicReport(atomicReport);
        }
    }

    @Override
    public void revokeTask(SessionId sessionId, TaskId taskId, TaskGeneration generation, String reason) {
        requireClientThread();
        if (activeSessionId == null || !activeSessionId.equals(sessionId)) return;
        // Drop all matching state before callbacks, which may synchronously re-enter the motor.
        MotorExecutionReport interrupted = atomicCoordinator.revokeTask(sessionId, taskId, generation, reason);
        applied.releaseIfIdle();
        leaseController.revokeTask(sessionId, taskId, generation, reason);
        if (interrupted != null) deliverAtomicReport(interrupted);
    }

    @Override
    public void releaseAllSimulatedInputs(String reason) {
        requireClientThread();
        // Emergency stop & player takeover MUST immediately release all simulated inputs and
        // preserve cursor items / player windows without depending on diagnostics or network.
        ControlLeaseReport leaseReport;
        try {
            leaseReport = leaseController.releaseAllSimulatedInputs(reason);
        } finally {
            // A failed input adapter must not leave a late window eligible for silent binding.
            MotorExecutionReport atomicReport = atomicCoordinator.onEmergencyOrTakeover(reason);
            applied.reset();
            if (atomicReport != null) {
                deliverAtomicReport(atomicReport);
            }
        }
        if (leaseReport != null) {
            deliverLeaseReport(leaseReport);
        }
    }

    @Override
    public Optional<ContainerSessionId> activeContainerSession() {
        return atomicCoordinator.activeContainerSession();
    }

    @Override
    public Optional<VerifiedWindow> verifiedWindow(ContainerSessionId window) {
        requireClientThread();
        return atomicCoordinator.verifiedWindow(window);
    }

    // --- ContainerWindowHook ---

    @Override
    public void onBlockUseObserved(BlockPos3 position, int face, long time) {
        requireClientThread();
        deliverApplied(applied.blockUse(position, face, time));
        observations.blockUse(position, face, time);
    }

    @Override
    public void onItemUseObserved(long time) {
        requireClientThread();
        deliverApplied(applied.competingAction());
    }

    @Override
    public void onWindowInitialized(int id, int type, int slots, long now) {
        requireClientThread();
        applied.windowInitialized(id, type, slots, now);
    }

    @Override
    public void onBlockStateApplied(BlockPos3 pos, int block, int meta, long now) {
        requireClientThread();
        applied.blockState(pos, block, meta, now);
    }

    @Override
    public void onBlockActionApplied(BlockPos3 pos, int block, int action, int value, long now) {
        requireClientThread();
        applied.blockAction(pos, block, action, value, now);
    }

    @Override
    public void onWindowIdObserved(int windowId, int windowType, int containerSlots, long time) {
        requireClientThread();
        observations.open(windowId, windowType, containerSlots, time);
    }

    @Override
    public void onWindowItemsObserved(int windowId, WindowItemCounts counts, long time) {
        requireClientThread();
        observations.items(windowId, counts, time);
    }

    @Override
    public void onSlotUpdateObserved(int windowId, int slotIndex, int count, long time) {
        requireClientThread();
        observations.slot(windowId, slotIndex, count, time);
    }

    @Override
    public void onWindowClickObserved(int windowId, int slotIndex, int button, int mode, short actionNumber, long time) {
        requireClientThread();
        deliverApplied(applied.competingAction());
        observations.click(windowId, slotIndex, button, mode, actionNumber, time);
    }

    @Override
    public void onWindowContentsApplied(int id, int count, long now) {
        requireClientThread();
        observations.contentsApplied(id, count, now);
        atomicCoordinator.onInventoryContentsApplied(id, count, now);
        deliverApplied(applied.contentsApplied(id, count, now));
    }

    @Override
    public void onInventorySlotApplied(int id, int slot, long now) {
        requireClientThread();
        atomicCoordinator.onInventorySlotApplied(id, slot, now);
        applied.physicalSlotApplied(id,slot,now);
    }

    @Override public void onNativeHandApplied(long now) {
        requireClientThread();
        deliverApplied(atomicCoordinator.onNativeHandApplied(now));
    }

    @Override
    public void onCursorApplied(boolean empty, long now) {
        requireClientThread();
        deliverApplied(applied.cursorApplied(empty, now));
    }

    private void deliverApplied(MotorExecutionReport report) {
        applied.releaseIfIdle();
        if (report != null) deliverAtomicReport(report);
    }

    @Override
    public ContainerHookDecision onWindowOpen(ContainerWindowEvent event) {
        requireClientThread();
        observations.display(event);
        // A player opening the inventory takes the controls, not ownership of a navigation task.
        leaseController.yieldForPlayerInput();
        if (applied.deferDisplay(event)) return ContainerHookDecision.HOLD_FOR_SYNC;
        List<MotorExecutionReport> reports = new ArrayList<MotorExecutionReport>(1);
        ContainerHookDecision decision = atomicCoordinator.onWindowOpen(event, reports);
        applied.releaseIfIdle();
        for (MotorExecutionReport report : reports) {
            deliverAtomicReport(report);
        }
        return decision;
    }

    @Override
    public void onWindowClosed(int windowId, long closedAtMonotonicNanos) {
        requireClientThread();
        try {
            observations.close(windowId, closedAtMonotonicNanos);
        } finally {
            MotorExecutionReport report = applied.windowClosed(windowId, closedAtMonotonicNanos);
            applied.releaseIfIdle();
            if (report != null) {
                deliverAtomicReport(report);
            }
        }
    }

    @Override
    public void onTransactionConfirmed(
        int windowId,
        short actionNumber,
        boolean accepted,
        long receivedAtMonotonicNanos) {
        requireClientThread();
        try {
            observations.transaction(windowId, actionNumber, accepted, receivedAtMonotonicNanos);
        } finally {
            MotorExecutionReport report = atomicCoordinator.onTransactionConfirmed(
                windowId,
                actionNumber,
                accepted,
                receivedAtMonotonicNanos);
            if (report != null) {
                deliverAtomicReport(report);
            }
        }
    }

    // --- Main-thread sync feeds for S30/S2F, Type B custom packets, and Type C direct blocks ---

    public void onWindowItemsSynced(
        int windowId,
        List<SlotSnapshot> containerSlots,
        List<SlotSnapshot> playerSlots,
        SlotSnapshot cursorSlot,
        long receivedAtMonotonicNanos) {
        requireClientThread();
        MotorExecutionReport report = atomicCoordinator.onWindowItemsSynced(
            windowId,
            containerSlots,
            playerSlots,
            cursorSlot,
            receivedAtMonotonicNanos);
        if (report != null) {
            deliverAtomicReport(report);
        }
    }

    public void onCustomProtocolUpdate(
        String adapterId,
        int windowId,
        List<SlotSnapshot> containerSlots,
        List<SlotSnapshot> playerSlots,
        SlotSnapshot cursorSlot,
        Map<String, String> protocolAttributes,
        long receivedAtMonotonicNanos) {
        requireClientThread();
        MotorExecutionReport report = atomicCoordinator.onCustomProtocolUpdate(
            adapterId,
            windowId,
            containerSlots,
            playerSlots,
            cursorSlot,
            protocolAttributes,
            receivedAtMonotonicNanos);
        if (report != null) {
            deliverAtomicReport(report);
        }
    }

    public void onDirectBlockStorageSynced(
        BlockPos3 targetPosition,
        MotorPlayerController.DirectStorageSnapshot afterStorage,
        List<SlotSnapshot> afterPlayerSlots,
        long receivedAtMonotonicNanos) {
        requireClientThread();
        MotorExecutionReport report = atomicCoordinator.onDirectBlockStorageSynced(
            targetPosition,
            afterStorage,
            afterPlayerSlots,
            receivedAtMonotonicNanos);
        if (report != null) {
            deliverAtomicReport(report);
        }
    }

    // --- SessionLifecycleListener ---

    @Override
    public void onSessionStarted(SessionId sessionId, DimensionId dimensionId, long epochMillis) {
        requireClientThread();
        this.activeSessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.activeDimensionId = Objects.requireNonNull(dimensionId, "dimensionId");
        observations.reset(sessionId, dimensionId);
        applied.discardSession();
        atomicCoordinator.onSessionInvalidated("NEW_SESSION_STARTED");
        leaseController.onSessionInvalidated("NEW_SESSION_STARTED");
    }

    @Override
    public void onSessionInvalidated(SessionId previousSessionId, String reason, long epochMillis) {
        requireClientThread();
        if (!Objects.equals(previousSessionId, activeSessionId)) {
            return;
        }
        this.activeSessionId = null;
        this.activeDimensionId = null;
        observations.reset(null, null);
        applied.discardSession();
        String effective = reason == null ? MotorReasonCodes.SESSION_STALE : reason;
        atomicCoordinator.onSessionInvalidated(effective);
        leaseController.onSessionInvalidated(effective);
    }

    public Optional<SessionId> activeSessionId() {
        return Optional.ofNullable(activeSessionId);
    }

    public Optional<DimensionId> activeDimensionId() {
        return Optional.ofNullable(activeDimensionId);
    }

    private void deliverAtomicReport(MotorExecutionReport report) {
        applied.releaseIfIdle();
        applied.publishConfirmed(report);
        MotorReportListener listener = this.reportListener;
        if (listener != null) {
            listener.onAtomicExecutionReport(report);
        }
    }

    private void deliverLeaseReport(ControlLeaseReport report) {
        MotorReportListener listener = this.reportListener;
        if (listener != null) {
            listener.onControlLeaseReport(report);
        }
    }
}
