package com.gtnhflow.platform.motor.container;

import static com.gtnhflow.platform.motor.container.AtomicCommand.parseInt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.internal.motor.MotorPrecheckResult;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.VerifiedWindow;
import com.gtnhflow.platform.motor.MotorClock;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.MotorPlayerController;
import com.gtnhflow.platform.motor.MotorReasonCodes;
import com.gtnhflow.platform.motor.MotorWorldTopology;
import com.gtnhflow.platform.motor.nav.ReachabilityAnalyzer;

/**
 * Atomic container session, 4-factor window verification, single in-flight click, cursor hold
 * protection, and MC 1.7.10 three-protocol confirmation coordinator
 * (specs/platform-motor.md §2–§4, M01–M04, M06).
 */
public final class AtomicExecutionCoordinator {

    private static final long DEFAULT_RECEIPT_TIMEOUT_MS = 2_000L;
    private static final long DEFAULT_RESYNC_TIMEOUT_MS = 1_500L;
    private static final long MAX_RECEIPT_TIMEOUT_MS = 60_000L;

    private final MotorClock clock;
    private final MotorPlayerController playerController;
    private final ReachabilityAnalyzer reachabilityAnalyzer;
    private final DiagnosticsSink diagnosticsSink;
    private final Map<String, ProtocolAdapter> protocolAdapters;
    private final FourFactorWindowVerifier windowVerifier = new FourFactorWindowVerifier();
    private final SlotDeltaVerifier slotDeltaVerifier = new SlotDeltaVerifier();

    private final Set<ActionId> consumedActions = new LinkedHashSet<ActionId>();
    private PendingAtomicOperation pendingOperation;
    private final TemporarySelection selection = new TemporarySelection();
    private long eventSeq;
    private String diagnosticsFailureType;

    public AtomicExecutionCoordinator(
        MotorClock clock,
        MotorPlayerController playerController,
        ReachabilityAnalyzer reachabilityAnalyzer,
        DiagnosticsSink diagnosticsSink,
        List<ProtocolAdapter> adapters) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.playerController = Objects.requireNonNull(playerController, "playerController");
        this.reachabilityAnalyzer = Objects.requireNonNull(reachabilityAnalyzer, "reachabilityAnalyzer");
        this.diagnosticsSink = diagnosticsSink;
        Map<String, ProtocolAdapter> map = new LinkedHashMap<String, ProtocolAdapter>();
        if (adapters != null) {
            for (ProtocolAdapter adapter : adapters) {
                if (adapter != null) {
                    map.put(adapter.adapterId(), adapter);
                }
            }
        }
        this.protocolAdapters = Collections.unmodifiableMap(map);
    }

    public boolean blocksContinuousControl() {
        return pendingOperation != null || windowVerifier.activeSession().isPresent()
            || (playerController.isWorldLoaded()
                && (playerController.currentOpenWindowId() != 0 || isCursorUnsafe(playerController.readCursorSlot())));
    }

    public Optional<ContainerSessionId> activeContainerSession() {
        return windowVerifier.activeSession().map(ContainerSessionState::sessionId);
    }

    boolean awaitingOpen() {
        return pendingOperation != null && pendingOperation.command.kind == ActionKind.OPEN_CONTAINER
            && windowVerifier.pendingOpen().isPresent();
    }

    boolean canHoldDisplay(long received) {
        long now = clock.monotonicNanos();
        return awaitingOpen() && received >= pendingOperation.lastEvidenceNanos
            && received <= now && now <= pendingOperation.receiptDeadlineNanos;
    }

    boolean awaitingClickResync() {
        return pendingOperation != null && pendingOperation.command.kind == ActionKind.CONTAINER_CLICK
            && (pendingOperation.awaitingResyncAfterS32Reject || pendingOperation.accepted);
    }

    Optional<ContainerSessionState> verifiedBaseline() {
        return windowVerifier.activeSession().filter(ContainerSessionState::isBaselineSynced);
    }

    void amendMappedSlot(ContainerSessionState state, List<SlotSnapshot> contents, long now) {
        if (now <= clock.monotonicNanos() && pendingOperation == null && verifiedBaseline().orElse(null) == state) {
            state.updateBaseline(contents,state.playerSlots(),state.cursorSlot(),now,clock.clientTick());
        }
    }

    public Optional<VerifiedWindow> verifiedWindow(ContainerSessionId window) {
        ContainerSessionState session = windowVerifier.activeSession().orElse(null);
        if (pendingOperation != null || session == null || !session.isOwnedByMotor() || !session.isBaselineSynced()
            || !window.equals(session.sessionId()) || session.windowId() != playerController.currentOpenWindowId()
            || !FourFactorWindowVerifier.matchesContainerType(session.containerTypeName(),
                playerController.currentOpenContainerType())) return Optional.empty();
        Map<Integer, Integer> mapping = playerController.backingSlots(session.windowId(), session.targetRef());
        if (mapping.isEmpty() && !playerController.windowTransport()
                .filter(t -> t.matches(session.windowId(), session.targetRef()) && !t.machineWindow()).isPresent()
            || !session.cursorSlot().equals(playerController.readCursorSlot())
            || !SlotDeltaVerifier.sameSlots(session.playerSlots(), playerController.readPlayerInventorySlots())
            || !SlotDeltaVerifier.sameSlots(session.containerSlots(), playerController.readContainerSlots(session.windowId()))) {
            return Optional.empty();
        }
        SnapshotStamp stamp = new SnapshotStamp(session.targetRef().sessionId(), session.targetRef().dimensionId(),
            TelemetrySource.CONTAINER_SYNC, session.lastEvidenceNanos(), session.baselineTick(), session.baselineVersion());
        ContainerInventorySnapshot inventory = new ContainerInventorySnapshot(session.targetRef(), stamp, true,
            session.containerSlots(), Collections.emptyList());
        return Optional.of(new VerifiedWindow(window, session.generation(), inventory, session.playerSlots(),
            session.cursorSlot(), mapping));
    }

    /**
     * Evaluates G06 feasibility for atomic actions.
     */
    public MotorPrecheckResult evaluateFeasibility(ActionRequest request) {
        // The capability is available at G06. G07 binds these exact parameters into a one-shot permit.
        if (request.actionKind() == ActionKind.CONTAINER_CLICK || request.actionKind() == ActionKind.ATOMIC_TRANSFER) {
            String direction = request.parameters().getOrDefault(MotorParameterKeys.OPERATION_DIRECTION,
                MotorParameterKeys.DIR_WITHDRAW);
            boolean insert = request.actionKind() == ActionKind.CONTAINER_CLICK
                ? MappedSlotOperation.insert(direction) || MotorParameterKeys.DIR_RETURN_ONE.equalsIgnoreCase(direction) || StorageSlotOperation.handled(direction)
                    && !(MotorParameterKeys.DIR_PICKUP_CARRIER.equals(direction)
                        && playerController.windowTransport().filter(WindowTransport::networkWindow).isPresent())
                : MotorParameterKeys.DIR_DEPOSIT.equalsIgnoreCase(direction)
                    || MotorParameterKeys.DIR_DIRECT_INSERT.equalsIgnoreCase(direction);
            AccessCapability required = insert ? AccessCapability.INSERT : AccessCapability.EXTRACT;
            if (request.requiredCapability() != required) {
                return rejectPrecheck("ACCESS_DENIED", "取放方向与授权不符，需 " + required,
                    Collections.singletonMap("requiredCapability", required.name()));
            }
        }
        return precheck(new AtomicCommand(request));
    }

    private MotorPrecheckResult precheck(AtomicCommand request) {
        if (!playerController.isWorldLoaded()) {
            return rejectPrecheck(MotorReasonCodes.NAV_UNLOADED_CHUNK, "客户端世界未加载", null);
        }
        if ((request.parameters.containsKey(MotorParameterKeys.INTERACT_FACE)
                && parseFace(request.parameters.get(MotorParameterKeys.INTERACT_FACE)) == null)
            || playerController.effectiveReach(request.parameters) <= 0) {
            return rejectPrecheck(MotorReasonCodes.INVALID_PARAMETERS, "交互面或触距无效", null);
        }
        if (pendingOperation != null) {
            return rejectPrecheck(MotorReasonCodes.IN_FLIGHT_CLICK_ACTIVE, "上一次操作仍在等待核对", null);
        }
        // Input alone says nothing about a transaction. Verify identity, cursor, slots and reach below.
        if (!validTimeout(request.parameters.get(MotorParameterKeys.RECEIPT_TIMEOUT_MS))
            || !validTimeout(request.parameters.get(MotorParameterKeys.RESYNC_TIMEOUT_MS))) {
            return rejectPrecheck(MotorReasonCodes.INVALID_PARAMETERS, "回执或重同步期限无效", null);
        }
        ActionKind kind = request.kind;
        if ((kind == ActionKind.OPEN_CONTAINER || kind == ActionKind.CLOSE_CONTAINER
            || kind == ActionKind.CONTAINER_CLICK) && !supportsWindow(request)) {
            if (kind == ActionKind.OPEN_CONTAINER && "CHEST".equals(request.parameters.get("storagePort"))) {
                return rejectPrecheck(MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH,
                    "请空手并确认目标箱子空闲、没有其他窗口，已停止自动开箱", null);
            }
            return rejectPrecheck(MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH,
                "尚未验证窗口目标、初始同步与交易号，已禁止自动开窗和点击", null);
        }
        if (kind == ActionKind.CONTAINER_CLICK || kind == ActionKind.ATOMIC_TRANSFER) {
            String raw = request.parameters.get(MotorParameterKeys.PROTOCOL_TYPE);
            if (raw != null && ProtocolChannelType.parseOrDefault(raw, null) == null) {
                return rejectPrecheck(MotorReasonCodes.PROTOCOL_UNSUPPORTED, "未知交互协议", null);
            }
        }
        switch (kind) {
            case OPEN_CONTAINER:
                return precheckOpenContainer(request);
            case CONTAINER_CLICK:
                return precheckContainerClick(request);
            case CLOSE_CONTAINER:
                return precheckCloseContainer(request);
            case ATOMIC_TRANSFER:
                return precheckAtomicTransfer(request);
            case SELECT_HOTBAR_SLOT:
                if (windowVerifier.activeSession().isPresent() || !selection.allowed(request, playerController)) {
                    return rejectPrecheck("HOTBAR_CHANGED", "选中格已变化或没有可临时选中的空格", null);
                }
                return new MotorPrecheckResult(true, "", "仅切换本地选中格", Collections.emptyMap());
            case RIGHT_CLICK_BLOCK:
            case PLACE_BLOCK:
                return rejectPrecheck(MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH,
                    "尚未提供可核对的服务端结果，已禁止该操作", null);
            default:
                return rejectPrecheck(
                    MotorReasonCodes.PROTOCOL_UNSUPPORTED,
                    "Unsupported atomic ActionKind: " + kind,
                    null);
        }
    }

    /**
     * Dispatches a single G07-authorized {@link ActionPermit}.
     */
    public MotorExecutionReport executeAtomic(ActionPermit permit) {
        Objects.requireNonNull(permit, "permit");
        long now = clock.monotonicNanos();
        AtomicCommand command = new AtomicCommand(permit);
        if (!consumedActions.add(command.actionId)) {
            return immediateReport(command, ActionOutcomeState.NOT_SENT, "DUPLICATE_ACTION_ID",
                "拒绝重复执行同一动作", 0L, now);
        }
        if (permit.isExpiredAt(now) || now < permit.issuedAtMonotonicNanos()
            || !permit.sessionId().equals(command.target.sessionId())) {
            return immediateReport(command, ActionOutcomeState.NOT_SENT, "PERMIT_INVALID",
                "许可已过期或会话不匹配", 0L, now);
        }
        if (!command.coversProtocol()) {
            String message = "许可缺少完整的物理资源范围，已取消发送";
            recordContainerEvent(DiagSeverity.WARN, MotorReasonCodes.RESOURCE_SCOPE_INVALID,
                message, command, command.container.map(ContainerSessionId::windowId).orElse(-1));
            return immediateReport(command, ActionOutcomeState.NOT_SENT, MotorReasonCodes.RESOURCE_SCOPE_INVALID,
                message, 0L, now);
        }
        MotorPrecheckResult check = precheck(command);
        if (!check.feasible()) {
            return immediateReport(command, ActionOutcomeState.NOT_SENT, check.reasonCode(), check.message(), 0L, now);
        }
        now = clock.monotonicNanos();
        if (permit.isExpiredAt(now)) {
            return immediateReport(command, ActionOutcomeState.NOT_SENT, "PERMIT_EXPIRED",
                "许可在发送前过期", 0L, now);
        }

        switch (command.kind) {
            case SELECT_HOTBAR_SLOT:
                if (!selection.apply(command, playerController)) {
                    return immediateReport(command, ActionOutcomeState.UNKNOWN, "HOTBAR_CHANGED", "未核实选中格", 0, now);
                }
                return immediateReport(command, ActionOutcomeState.CONFIRMED, "LOCAL_SELECTION",
                    "已核实本地选中格，未移动物品", 0, now);
            case OPEN_CONTAINER:
                return dispatchOpenContainer(command, now);
            case CONTAINER_CLICK:
                return dispatchContainerClick(command, now);
            case CLOSE_CONTAINER:
                return dispatchCloseContainer(command, now);
            case ATOMIC_TRANSFER:
                return dispatchAtomicTransfer(command, now);
            default:
                return immediateReport(
                    command,
                    ActionOutcomeState.NOT_SENT,
                    MotorReasonCodes.PROTOCOL_UNSUPPORTED,
                    "Unsupported atomic ActionKind: " + command.kind,
                    0L,
                    now);
        }
    }

    /**
     * Mixin forwarding hook for container window open events (four-factor verification).
     */
    public ContainerHookDecision onWindowOpen(
        ContainerWindowEvent event,
        List<MotorExecutionReport> outReports) {
        if (pendingOperation != null && pendingOperation.command.kind == ActionKind.OPEN_CONTAINER
            && (event.receivedAtMonotonicNanos() > clock.monotonicNanos()
                || clock.monotonicNanos() > pendingOperation.receiptDeadlineNanos
                || !playerController.isWorldLoaded()
                || event.windowId() != playerController.currentOpenWindowId()
                || !FourFactorWindowVerifier.matchesContainerType(event.containerTypeName(),
                    playerController.currentOpenContainerType()))) {
            windowVerifier.clearPendingOpen();
        }
        FourFactorWindowVerifier.WindowOpenVerification verification = windowVerifier.onWindowOpen(event);
        recordContainerEvent(
            verification.boundMotorWindow() ? DiagSeverity.INFO : DiagSeverity.WARN,
            verification.reasonCode(),
            verification.message(),
            pendingOperation != null ? pendingOperation.command : null,
            event.windowId());

        if (verification.boundMotorWindow() && verification.boundSession().isPresent()) {
            ContainerSessionState session = verification.boundSession().get();
            if (pendingOperation != null && pendingOperation.command.kind == ActionKind.OPEN_CONTAINER) {
                pendingOperation.boundWindowId = session.windowId();
                pendingOperation.boundOpenSequence = session.openSequence();
                pendingOperation.boundContainerSessionId = session.sessionId();
            }
            return ContainerHookDecision.SUPPRESS_GUI_OPEN;
        }

        // If an open request or in-flight click was waiting and window ownership was lost/stolen,
        // settle or keep safe without clicking or closing player's new window (M03).
        if (pendingOperation != null) {
            if (pendingOperation.command.kind == ActionKind.OPEN_CONTAINER) {
                MotorExecutionReport report = settlePending(
                    ActionOutcomeState.UNKNOWN,
                    verification.reasonCode(),
                    verification.message(),
                    0L,
                    false,
                    clock.monotonicNanos());
                if (report != null && outReports != null) {
                    outReports.add(report);
                }
            } else if (verification.previousBindingLost()) {
                MotorExecutionReport report = settlePending(
                    ActionOutcomeState.UNKNOWN,
                    verification.reasonCode(),
                    "Window binding lost while operation was in flight; never clicking or closing player window",
                    0L,
                    false,
                    clock.monotonicNanos());
                if (report != null && outReports != null) {
                    outReports.add(report);
                }
            }
        }
        return ContainerHookDecision.PASS_THROUGH;
    }

    /**
     * Mixin forwarding hook for container window close events.
     */
    public MotorExecutionReport onWindowClosed(int windowId, long closedAtMonotonicNanos) {
        if (windowVerifier.activeSession().filter(session -> session.windowId() == windowId
            && closedAtMonotonicNanos < session.lastEvidenceNanos()).isPresent()) {
            return null;
        }
        boolean wasActiveMotorWindow = windowVerifier.onWindowClosed(windowId);
        if (!wasActiveMotorWindow) {
            return null;
        }
        recordContainerEvent(
            DiagSeverity.INFO,
            MotorReasonCodes.WINDOW_CLOSED,
            "Motor-owned windowId=" + windowId + " closed",
            pendingOperation != null ? pendingOperation.command : null,
            windowId);

        if (pendingOperation != null && pendingOperation.boundWindowId == windowId) {
            return settlePending(
                ActionOutcomeState.UNKNOWN,
                MotorReasonCodes.WINDOW_CHANGED,
                "Container window closed before in-flight action receipt was confirmed",
                0L,
                false,
                closedAtMonotonicNanos);
        }
        return null;
    }

    /**
     * Type A confirmation receipt: {@code S32PacketConfirmTransaction} forwarded from mixin
     * (M01 / M02 / M06).
     */
    public MotorExecutionReport onTransactionConfirmed(
        int windowId,
        short actionNumber,
        boolean accepted,
        long receivedAtMonotonicNanos) {
        if (pendingOperation == null || pendingOperation.protocolType != ProtocolChannelType.VANILLA_CONTAINER_S32
            || pendingOperation.command.kind != ActionKind.CONTAINER_CLICK) {
            recordContainerEvent(
                DiagSeverity.DEBUG,
                "STALE_OR_DUPLICATE_S32",
                "Ignored unmatched/duplicate S32(windowId=" + windowId
                    + ", actionNumber=" + actionNumber + ", accepted=" + accepted + ")",
                null,
                windowId);
            return null;
        }

        // Strict windowId, openSequence, and actionNumber matching (M02)
        Optional<ContainerSessionState> activeOpt = windowVerifier.activeSession();
        if (!activeOpt.isPresent()) {
            return null;
        }
        ContainerSessionState session = activeOpt.get();
        if (pendingOperation.boundWindowId != windowId
            || session.windowId() != windowId
            || session.openSequence() != pendingOperation.boundOpenSequence
            || !pendingOperation.hasActionNumber
            || pendingOperation.actionNumber != actionNumber) {
            recordContainerEvent(
                DiagSeverity.WARN,
                "OUT_OF_ORDER_S32_IGNORED",
                "Ignored S32 mismatch: expected (win=" + pendingOperation.boundWindowId
                    + ", seq=" + pendingOperation.boundOpenSequence
                    + ", act=" + pendingOperation.actionNumber
                    + "), got (win=" + windowId + ", act=" + actionNumber + ")",
                pendingOperation.command,
                windowId);
            return null;
        }

        MotorExecutionReport expired = onClientTick(clock.monotonicNanos());
        if (expired != null) {
            return expired;
        }
        if (!acceptTime(receivedAtMonotonicNanos) || pendingOperation.awaitingResyncAfterS32Reject
            || pendingOperation.accepted) {
            recordContainerEvent(DiagSeverity.DEBUG, "STALE_OR_DUPLICATE_S32",
                "拒绝迟到或重复的交易回执", pendingOperation.command, windowId);
            return null;
        }
        pendingOperation.lastEvidenceNanos = receivedAtMonotonicNanos;
        if (accepted) {
            pendingOperation.accepted = true;
            return verifyClick(session, playerController.readContainerSlots(windowId),
                playerController.readPlayerInventorySlots(), playerController.readCursorSlot(), receivedAtMonotonicNanos);
        }

        // The first negative receipt freezes the click. Neither another S32 nor a local prediction
        // can resolve it or extend the resync deadline.
        pendingOperation.awaitingResyncAfterS32Reject = true;
        long resyncMs = parseLong(pendingOperation.command.parameters.get(MotorParameterKeys.RESYNC_TIMEOUT_MS),
            DEFAULT_RESYNC_TIMEOUT_MS);
        pendingOperation.resyncDeadlineNanos = deadline(receivedAtMonotonicNanos, resyncMs);
        recordContainerEvent(DiagSeverity.WARN, MotorReasonCodes.S32_REJECTED_AWAITING_RESYNC,
            "收到否定回执，等待完整重同步，交易号 " + actionNumber, pendingOperation.command, windowId);
        return null;
    }

    private static long deadline(long now, long millis) {
        long duration = millis * 1_000_000L;
        return now > Long.MAX_VALUE - duration ? Long.MAX_VALUE : now + duration;
    }

    private boolean acceptTime(long receivedAt) {
        return pendingOperation != null && receivedAt >= pendingOperation.lastEvidenceNanos
            && receivedAt <= clock.monotonicNanos();
    }

    private MotorExecutionReport verifyClick(ContainerSessionState session, List<SlotSnapshot> container,
        List<SlotSnapshot> player, SlotSnapshot cursor, long receivedAt) {
        PendingAtomicOperation op = pendingOperation;
        if (!SlotDeltaVerifier.sameLayout(op.beforeContainerSlots, container)
            || !SlotDeltaVerifier.sameLayout(op.beforePlayerSlots, player) || !SlotDeltaVerifier.validCursor(cursor)) {
            recordContainerEvent(DiagSeverity.WARN, MotorReasonCodes.WINDOW_BASELINE_NOT_SYNCED,
                "确认后快照不完整，等待完整同步", op.command, session.windowId());
            return null;
        }
        SlotDeltaVerifier.VerificationResult result = MappedSlotOperation.insert(op.transferExpectation.direction())
            ? MappedSlotOperation.verify(op.transferExpectation, op.beforeContainerSlots, container, op.beforePlayerSlots,
                player, op.beforeCursor, cursor, op.awaitingResyncAfterS32Reject)
            : StorageSlotOperation.handled(op.transferExpectation.direction())
            ? StorageSlotOperation.verify(op.transferExpectation, op.beforeContainerSlots, container, op.beforePlayerSlots,
                player, op.beforeCursor, cursor, op.awaitingResyncAfterS32Reject, op.internalBefore,
                playerController.windowTransport().get().internalCount(op.transferExpectation.expectedItem().get()))
            : slotDeltaVerifier.verifyContainerClick(op.transferExpectation, op.beforeContainerSlots, container,
                op.beforePlayerSlots, player, op.beforeCursor, cursor, op.awaitingResyncAfterS32Reject);
        if (result.state() == ActionOutcomeState.PENDING) {
            return null;
        }
        if (result.unrelatedMutationObserved()) {
            recordExternalMutation(op.command, result.unrelatedMutationSummary());
        }
        session.updateBaseline(container, player, cursor, receivedAt, clock.clientTick());
        return settlePendingWithSnapshots(result.state(), result.reasonCode(), result.message(),
            result.verifiedUnits(), result.unrelatedMutationObserved(), container, player, cursor, receivedAt);
    }

    /** Authoritative full window snapshot. Never infer missing slots from local prediction. */
    public MotorExecutionReport onWindowItemsSynced(
        int windowId, List<SlotSnapshot> containerSlots, List<SlotSnapshot> playerSlots,
        SlotSnapshot cursorSlot, long receivedAtMonotonicNanos) {
        MotorExecutionReport expired = onClientTick(clock.monotonicNanos());
        if (expired != null) {
            return expired;
        }
        ContainerSessionState session = windowVerifier.activeSession().orElse(null);
        if (session == null || session.windowId() != windowId
            || receivedAtMonotonicNanos < session.lastEvidenceNanos()
            || receivedAtMonotonicNanos > clock.monotonicNanos()) {
            return null;
        }
        PendingAtomicOperation op = pendingOperation;
        if (op != null && (!acceptTime(receivedAtMonotonicNanos) || !session.sessionId().equals(op.boundContainerSessionId))) {
            return null;
        }
        if (op != null) {
            op.lastEvidenceNanos = receivedAtMonotonicNanos;
            if (op.command.kind == ActionKind.CONTAINER_CLICK) {
                if (op.awaitingResyncAfterS32Reject || op.accepted) {
                    return verifyClick(session, containerSlots, playerSlots, cursorSlot, receivedAtMonotonicNanos);
                }
                return null;
            }
            if (op.command.kind != ActionKind.OPEN_CONTAINER) {
                return null;
            }
        }

        boolean standardChest = FourFactorWindowVerifier.matchesContainerType("ContainerChest", session.containerTypeName());
        if (!SlotDeltaVerifier.completeInventory(playerSlots) || !SlotDeltaVerifier.validCursor(cursorSlot)
            || !SlotDeltaVerifier.sameLayout(playerController.readContainerSlots(windowId), containerSlots)
            || (standardChest && containerSlots.isEmpty())) {
            session.invalidateBaseline();
            recordContainerEvent(DiagSeverity.WARN, MotorReasonCodes.WINDOW_BASELINE_NOT_SYNCED,
                "等待完整的窗口、背包与光标基线", op == null ? null : op.command, windowId);
            return null;
        }
        session.updateBaseline(containerSlots, playerSlots, cursorSlot, receivedAtMonotonicNanos, clock.clientTick());
        if (op == null) {
            return null;
        }
        if (isCursorUnsafe(cursorSlot) || isCursorUnsafe(playerController.readCursorSlot())) {
            return settlePendingWithSnapshots(ActionOutcomeState.UNKNOWN, MotorReasonCodes.CURSOR_OCCUPIED,
                "开窗后光标非空或未知", 0L, false, containerSlots, playerSlots, cursorSlot, receivedAtMonotonicNanos);
        }
        return settlePendingWithSnapshots(ActionOutcomeState.CONFIRMED, MotorReasonCodes.WINDOW_BOUND,
            "已核对窗口身份和初始同步", 1L, false, containerSlots, playerSlots, cursorSlot, receivedAtMonotonicNanos);
    }

    /** Native single-item retrieval is not predicted locally. Only the server hand callback
     * can settle it. The subsequent placement still needs a separate, numbered transaction. */
    private static boolean nativeHand(Map<String,String> parameters) {
        String direction = parameters.get(MotorParameterKeys.OPERATION_DIRECTION);
        return "TAKE_SINGLE".equals(direction) || "FILL_CARRIER".equals(direction);
    }

    public MotorExecutionReport onNativeHandApplied(long now) {
        PendingAtomicOperation op = pendingOperation;
        if (op == null || op.protocolType != ProtocolChannelType.CUSTOM_PACKET_ADAPTER
            || !nativeHand(op.command.parameters)
            || !acceptTime(now)) return null;
        MotorExecutionReport expired = onClientTick(clock.monotonicNanos());
        if (expired != null) return expired;
        ContainerSessionState session = windowVerifier.activeSession().orElse(null);
        boolean filling = "FILL_CARRIER".equals(op.command.parameters.get(MotorParameterKeys.OPERATION_DIRECTION));
        ItemKey key = parseItemKey(op.command.parameters);
        SlotSnapshot cursor = playerController.readCursorSlot();
        List<SlotSnapshot> player = playerController.readPlayerInventorySlots();
        List<SlotSnapshot> container = playerController.readContainerSlots(op.boundWindowId);
        if (session == null || !session.sessionId().equals(op.boundContainerSessionId)
            || !playerController.windowTransport().filter(WindowTransport::networkWindow).isPresent()
            || !playerController.windowTransport().get().matches(op.boundWindowId, op.command.target)
            || !matchesStack(cursor,key,filling ? 1 : op.beforeCursor.count() + 1)
            || !SlotDeltaVerifier.sameSlots(op.beforePlayerSlots,player)
            || !SlotDeltaVerifier.sameSlots(op.beforeContainerSlots,container)) {
            return onEmergencyOrTakeover(MotorReasonCodes.CURSOR_MISMATCH);
        }
        session.updateBaseline(container, player, cursor, now, clock.clientTick());
        session.confirmPickup(cursor,-1);
        return settlePendingWithSnapshots(ActionOutcomeState.CONFIRMED, MotorReasonCodes.CUSTOM_PROTOCOL_CONFIRMED,
            "终端已确认一件进入临时持物位，尚未入包", filling ? 1000L : 1L, false, container, player, cursor, now);
    }

    public MotorExecutionReport onCustomProtocolUpdate(
        String adapterId,
        int windowId,
        List<SlotSnapshot> containerSlots,
        List<SlotSnapshot> playerSlots,
        SlotSnapshot cursorSlot,
        Map<String, String> protocolAttributes,
        long receivedAtMonotonicNanos) {
        if (pendingOperation == null
            || pendingOperation.protocolType != ProtocolChannelType.CUSTOM_PACKET_ADAPTER
            || nativeHand(pendingOperation.command.parameters)
            || !pendingOperation.adapterId.equals(adapterId)) {
            return null;
        }
        MotorExecutionReport expired = onClientTick(clock.monotonicNanos());
        if (expired != null) {
            return expired;
        }
        if (pendingOperation.boundWindowId != windowId || !acceptTime(receivedAtMonotonicNanos)
            || !SlotDeltaVerifier.sameLayout(pendingOperation.beforeContainerSlots, containerSlots)
            || !SlotDeltaVerifier.completeInventory(playerSlots) || !SlotDeltaVerifier.validCursor(cursorSlot)) {
            return null;
        }

        pendingOperation.lastEvidenceNanos = receivedAtMonotonicNanos;
        if (isCursorUnsafe(cursorSlot)) {
            return settlePendingWithSnapshots(ActionOutcomeState.UNKNOWN, MotorReasonCodes.CURSOR_MISMATCH,
                "同步时光标发生意外变化", 0L, false, containerSlots, playerSlots, cursorSlot, receivedAtMonotonicNanos);
        }
        ProtocolAdapter adapter = protocolAdapters.get(adapterId);
        if (adapter == null) {
            return settlePending(
                ActionOutcomeState.UNKNOWN,
                MotorReasonCodes.ADAPTER_UNAVAILABLE,
                "Custom protocol adapter unavailable during receipt evaluation: " + adapterId,
                0L,
                false,
                receivedAtMonotonicNanos);
        }

        ProtocolAdapter.ProtocolEvidence evidence = new ProtocolAdapter.ProtocolEvidence(
            adapterId,
            pendingOperation.command.parameters,
            pendingOperation.beforeContainerSlots,
            containerSlots,
            pendingOperation.beforePlayerSlots,
            playerSlots,
            pendingOperation.beforeCursor,
            cursorSlot,
            pendingOperation.beforeFluids,
            Collections.<FluidSlotSnapshot>emptyList(),
            protocolAttributes);

        Optional<ProtocolAdapter.ProtocolEvaluation> evalOpt = adapter.evaluateUpdate(evidence);
        if (!evalOpt.isPresent() || evalOpt.get().state() == ActionOutcomeState.PENDING) {
            // Stay PENDING until authoritative player/slot evidence arrives (e.g. AE2 ME total alone)
            return null;
        }

        ProtocolAdapter.ProtocolEvaluation eval = evalOpt.get();
        if (windowVerifier.activeSession().isPresent() && windowVerifier.activeSession().get().windowId() == windowId) {
            windowVerifier.activeSession().get().updateBaseline(containerSlots, playerSlots, cursorSlot,
                receivedAtMonotonicNanos, clock.clientTick());
        }
        return settlePendingWithSnapshots(
            eval.state(),
            eval.reasonCode(),
            eval.message(),
            eval.verifiedUnits(),
            eval.unrelatedMutationObserved(),
            containerSlots,
            playerSlots,
            cursorSlot,
            receivedAtMonotonicNanos);
    }

    /**
     * Type C direct block interaction sync callback (StorageDrawers / JABBA / GT chest & tank) (M02).
     */
    public MotorExecutionReport onDirectBlockStorageSynced(
        BlockPos3 targetPosition,
        MotorPlayerController.DirectStorageSnapshot afterStorage,
        List<SlotSnapshot> afterPlayerSlots,
        long receivedAtMonotonicNanos) {
        if (pendingOperation == null
            || pendingOperation.protocolType != ProtocolChannelType.DIRECT_BLOCK_INTERACTION
            || !pendingOperation.command.target.position().equals(targetPosition)) {
            return null;
        }

        MotorExecutionReport expired = onClientTick(clock.monotonicNanos());
        if (expired != null) {
            return expired;
        }
        return verifyDirect(afterStorage, afterPlayerSlots, receivedAtMonotonicNanos);
    }

    private MotorExecutionReport verifyDirect(MotorPlayerController.DirectStorageSnapshot afterStorage,
        List<SlotSnapshot> afterPlayerSlots, long receivedAtMonotonicNanos) {
        if (!acceptTime(receivedAtMonotonicNanos) || afterStorage == null
            || !SlotDeltaVerifier.completeInventory(afterPlayerSlots)
            || !SlotDeltaVerifier.sameLayout(pendingOperation.beforeContainerSlots, afterStorage.itemSlots())) {
            return null;
        }
        pendingOperation.lastEvidenceNanos = receivedAtMonotonicNanos;
        if (isCursorUnsafe(playerController.readCursorSlot())) {
            return settlePending(ActionOutcomeState.UNKNOWN, MotorReasonCodes.CURSOR_MISMATCH,
                "同步时光标发生意外变化", 0L, false, receivedAtMonotonicNanos);
        }
        ProtocolAdapter adapter = protocolAdapters.get(pendingOperation.adapterId);
        if (adapter == null) {
            return settlePending(
                ActionOutcomeState.UNKNOWN,
                MotorReasonCodes.ADAPTER_UNAVAILABLE,
                "Direct block adapter unavailable: " + pendingOperation.adapterId,
                0L,
                false,
                receivedAtMonotonicNanos);
        }

        List<SlotSnapshot> afterTargetSlots = afterStorage.itemSlots();
        List<FluidSlotSnapshot> afterFluids = afterStorage.fluidSlots();

        ProtocolAdapter.ProtocolEvidence evidence = new ProtocolAdapter.ProtocolEvidence(
            pendingOperation.adapterId,
            pendingOperation.command.parameters,
            pendingOperation.beforeContainerSlots,
            afterTargetSlots,
            pendingOperation.beforePlayerSlots,
            afterPlayerSlots,
            pendingOperation.beforeCursor,
            playerController.readCursorSlot(),
            pendingOperation.beforeFluids,
            afterFluids,
            Collections.<String, String>emptyMap());

        Optional<ProtocolAdapter.ProtocolEvaluation> evalOpt = adapter.evaluateUpdate(evidence);
        if (!evalOpt.isPresent() || evalOpt.get().state() == ActionOutcomeState.PENDING) {
            return null;
        }

        ProtocolAdapter.ProtocolEvaluation eval = evalOpt.get();
        return settlePendingWithSnapshots(
            eval.state(),
            eval.reasonCode(),
            eval.message(),
            eval.verifiedUnits(),
            eval.unrelatedMutationObserved(),
            afterTargetSlots,
            afterPlayerSlots,
            playerController.readCursorSlot(),
            receivedAtMonotonicNanos);
    }

    /** A full player window update also carries slots 9..44, including the hotbar. */
    public void onInventoryContentsApplied(int id, int count, long now) {
        PendingAtomicOperation op = pendingOperation;
        if (id != 0 || count < 45 || op == null || op.protocolType != ProtocolChannelType.DIRECT_BLOCK_INTERACTION
            || !acceptTime(now)) return;
        op.appliedSlots.clear();
        for (SlotSnapshot slot : playerController.readPlayerInventorySlots()) {
            if (slot.slotIndex() >= 0 && slot.slotIndex() < 36) op.appliedSlots.put(slot.slotIndex(), slot);
        }
    }

    /** Record only actual writes into the player's main inventory, never a local prediction. */
    public void onInventorySlotApplied(int id, int slot, long now) {
        PendingAtomicOperation op = pendingOperation;
        if (op == null || id != 0 || op.protocolType != ProtocolChannelType.DIRECT_BLOCK_INTERACTION
            || slot < 9 || slot > 44 || !acceptTime(now)) return;
        int index = slot >= 36 ? slot - 36 : slot;
        for (SlotSnapshot observed : playerController.readPlayerInventorySlots()) {
            if (observed.slotIndex() == index) op.appliedSlots.put(index, observed);
        }
    }

    private MotorExecutionReport pollDirect(PendingAtomicOperation op, long now) {
        BlockTransferTransport live = playerController.blockTransfers().orElse(null);
        if (live == null) return null;
        if (!live.stillCurrent(op.command.target)) return onEmergencyOrTakeover("TARGET_CHANGED");
        if (op.appliedSlots.isEmpty()) return null;
        List<SlotSnapshot> after = playerController.readPlayerInventorySlots();
        for (SlotSnapshot slot : after) {
            if (!op.beforePlayerSlots.contains(slot) && !slot.equals(op.appliedSlots.get(slot.slotIndex()))) return null;
        }
        return verifyDirect(playerController.readDirectBlockStorage(op.command.target.position()).orElse(null), after, now);
    }

    /** Checks pending receipt / resync timeouts on the client main thread. */
    public MotorExecutionReport onClientTick(long nowMonotonicNanos) {
        if (pendingOperation == null && !windowVerifier.activeSession().isPresent()) {
            return null;
        }
        if (!playerController.isWorldLoaded()) {
            return onEmergencyOrTakeover(MotorReasonCodes.SESSION_STALE);
        }
        ContainerSessionState session = windowVerifier.activeSession().orElse(null);
        if (session != null && (session.windowId() != playerController.currentOpenWindowId()
            || playerController.windowTransport().filter(t -> !t.matches(session.windowId(), session.targetRef())).isPresent()
            || !FourFactorWindowVerifier.matchesContainerType(session.containerTypeName(),
                playerController.currentOpenContainerType()))) {
            return onEmergencyOrTakeover(MotorReasonCodes.WINDOW_CHANGED);
        }
        if (pendingOperation == null) {
            if (session != null && session.isBaselineSynced()
                && !session.cursorSlot().equals(playerController.readCursorSlot())) {
                session.invalidateBaseline();
                recordContainerEvent(DiagSeverity.WARN, MotorReasonCodes.CURSOR_MISMATCH,
                    "光标偏离可信基线，已撤销持物归属", null, session.windowId());
            }
            return null;
        }
        if (pendingOperation.awaitingResyncAfterS32Reject) {
            if (nowMonotonicNanos > pendingOperation.resyncDeadlineNanos) {
                return settlePending(
                    ActionOutcomeState.UNKNOWN,
                    MotorReasonCodes.S32_RESYNC_TIMEOUT,
                    "Timed out waiting for authoritative resync after S32(false)",
                    0L,
                    false,
                    nowMonotonicNanos);
            }
            return null;
        }

        if (nowMonotonicNanos > pendingOperation.receiptDeadlineNanos) {
            if (pendingOperation.command.kind == ActionKind.OPEN_CONTAINER) {
                windowVerifier.clearPendingOpen();
            }
            String code = pendingOperation.protocolType == ProtocolChannelType.CUSTOM_PACKET_ADAPTER
                && "ae2_terminal".equals(pendingOperation.adapterId)
                ? MotorReasonCodes.AE2_NETWORK_TOTAL_INSUFFICIENT
                : MotorReasonCodes.RECEIPT_TIMEOUT;
            return settlePending(
                ActionOutcomeState.UNKNOWN,
                code,
                "Timed out waiting for server confirmation receipt for " + pendingOperation.command.kind,
                0L,
                false,
                nowMonotonicNanos);
        }
        return pendingOperation.protocolType == ProtocolChannelType.DIRECT_BLOCK_INTERACTION
            ? pollDirect(pendingOperation, nowMonotonicNanos) : null;
    }

    /** An armed open always has a pending operation. A confirmed window can outlive that operation. */
    public MotorExecutionReport revokeTask(SessionId sessionId, TaskId taskId, TaskGeneration generation, String reason) {
        selection.revoke(sessionId, taskId, generation);
        if (pendingOperation != null) {
            AtomicCommand command = pendingOperation.command;
            if (!command.target.sessionId().equals(sessionId) || !command.taskId.equals(taskId)
                || !command.generation.equals(generation)) return null;
            return onEmergencyOrTakeover(reason == null ? "TASK_REVOKED" : reason);
        }
        ContainerSessionState window = windowVerifier.activeSession().orElse(null);
        if (window != null && window.targetRef().sessionId().equals(sessionId)
            && window.sessionId().taskId().equals(taskId) && window.generation().equals(generation)) {
            windowVerifier.invalidateActiveSession();
            recordContainerEvent(DiagSeverity.INFO, "TASK_REVOKED", "任务代次已撤销，窗口交还玩家",
                null, window.windowId());
        }
        return null;
    }

    /**
     * Handles emergency stop / player takeover without clicking back, dropping cursor items,
     * or closing player windows (M03).
     */
    public MotorExecutionReport onEmergencyOrTakeover(String reason) {
        // Never touch cursor items, never reverse-click, never send close window!
        windowVerifier.clearPendingOpen();
        windowVerifier.invalidateActiveSession();
        if (pendingOperation == null) {
            return null;
        }
        return settlePendingWithSnapshots(ActionOutcomeState.UNKNOWN,
            reason == null ? MotorReasonCodes.EMERGENCY_STOPPED : reason, "操作在核对完成前已被撤销",
            0L, false, Collections.emptyList(), Collections.emptyList(), null, clock.monotonicNanos());
    }

    public void onSessionInvalidated(String reason) {
        selection.clear();
        windowVerifier.resetForNewWorldSession();
        playerController.blockTransfers().ifPresent(BlockTransferTransport::reset);
        pendingOperation = null;
        consumedActions.clear();
    }

    // --- G06 Prechecks ---

    private boolean supportsWindow(AtomicCommand request) {
        return playerController.windowTransport().map(t -> t.supports(request.kind, request.target, request.parameters))
            .orElseGet(playerController::supportsVerifiedWindowProtocol);
    }

    private MotorPrecheckResult precheckOpenContainer(AtomicCommand request) {
        String requiredAdapter = request.parameters.get(MotorParameterKeys.ADAPTER_ID);
        if (requiredAdapter != null) {
            ProtocolAdapter adapter = protocolAdapters.get(requiredAdapter);
            if (adapter == null || !adapter.isAvailable() || !playerController.supportsProtocolAdapter(requiredAdapter)) {
                return rejectPrecheck(MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH, "窗口传输协议尚未验证", null);
            }
        }
        SlotSnapshot cursor = playerController.readCursorSlot();
        if (isCursorUnsafe(cursor)) {
            return rejectPrecheck(
                MotorReasonCodes.CURSOR_OCCUPIED,
                "Cannot open container while player cursor holds an item (" + cursor + ")",
                Collections.singletonMap("cursor", String.valueOf(cursor)));
        }
        if (!SlotDeltaVerifier.completeInventory(playerController.readPlayerInventorySlots())) {
            return rejectPrecheck(MotorReasonCodes.WINDOW_BASELINE_NOT_SYNCED, "背包基线不完整", null);
        }
        if (request.parameters.getOrDefault(MotorParameterKeys.EXPECTED_CONTAINER_TYPE, "").trim().isEmpty()) {
            return rejectPrecheck(MotorReasonCodes.WINDOW_TYPE_MISMATCH, "未指定预期容器类型", null);
        }
        if (windowVerifier.activeSession().isPresent() || playerController.currentOpenWindowId() != 0) {
            return rejectPrecheck(
                MotorReasonCodes.WINDOW_CONFLICT,
                "Another container window is already open (windowId=" + playerController.currentOpenWindowId() + ")",
                Collections.singletonMap("openWindowId", String.valueOf(playerController.currentOpenWindowId())));
        }

        if (portable(request)) {
            return playerController.windowTransport().isPresent()
                ? new MotorPrecheckResult(true, "", "已核实手持终端", Collections.emptyMap())
                : rejectPrecheck(MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH,"没有已核实的手持终端传输",null);
        }
        BlockPos3 target = request.target.position();
        MotorWorldTopology topology = playerController.captureTopologySnapshot(target, 2);
        BlockFace preferredFace = parseFace(request.parameters.get(MotorParameterKeys.INTERACT_FACE));
        double reach = playerController.effectiveReach(request.parameters);
        boolean requireLid = true;

        ReachabilityAnalyzer.ReachabilityReport reachReport = reachabilityAnalyzer.evaluateDirectInteraction(
            topology,
            playerController.playerFeet(),
            playerController.playerEyePosition(),
            target,
            preferredFace,
            reach,
            requireLid);
        if (!reachReport.reachableNow()) {
            return new MotorPrecheckResult(
                false,
                reachReport.reasonCode(),
                reachReport.message(),
                reachReport.toMeasuredValues());
        }
        return new MotorPrecheckResult(true, "", reachReport.message(), reachReport.toMeasuredValues());
    }

    private MotorPrecheckResult precheckWindow(AtomicCommand request) {
        String error = windowVerifier.verifyActiveBinding(
            request.container.orElse(null),
            request.taskId,
            request.target,
            playerController.currentOpenWindowId(),
            playerController.currentOpenContainerType());
        if (!error.isEmpty()) {
            return rejectPrecheck(error, "窗口、任务或目标身份发生变化", null);
        }
        ContainerSessionState session = windowVerifier.activeSession().get();
        if (!session.isBaselineSynced() || !session.generation().equals(request.generation)) {
            return rejectPrecheck(MotorReasonCodes.WINDOW_BASELINE_NOT_SYNCED, "当前任务代次没有可信的窗口基线", null);
        }
        if (!session.cursorSlot().equals(playerController.readCursorSlot())) {
            session.invalidateBaseline();
            return rejectPrecheck(MotorReasonCodes.CURSOR_MISMATCH, "光标已偏离可信基线", null);
        }
        if (!SlotDeltaVerifier.sameSlots(session.containerSlots(), playerController.readContainerSlots(session.windowId()))
            || !SlotDeltaVerifier.sameSlots(session.playerSlots(), playerController.readPlayerInventorySlots())) {
            return rejectPrecheck(MotorReasonCodes.WINDOW_CHANGED, "当前槽位与可信窗口基线不一致", null);
        }
        return new MotorPrecheckResult(true, "", "窗口核对完成", Collections.emptyMap());
    }

    private MotorPrecheckResult precheckContainerClick(AtomicCommand request) {
        MotorPrecheckResult window = precheckWindow(request);
        if (!window.feasible()) {
            return window;
        }
        Map<String, String> params = request.parameters;
        ProtocolChannelType protocol = ProtocolChannelType.parseOrDefault(
            params.get(MotorParameterKeys.PROTOCOL_TYPE), ProtocolChannelType.VANILLA_CONTAINER_S32);
        ContainerSessionState session = windowVerifier.activeSession().get();
        if (protocol != ProtocolChannelType.VANILLA_CONTAINER_S32
            || (!playerController.windowTransport().isPresent()
                && !FourFactorWindowVerifier.matchesContainerType("ContainerChest", session.containerTypeName()))) {
            return rejectPrecheck(MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH, "此容器没有已验证的标准点击协议", null);
        }

        String direction = params.getOrDefault(MotorParameterKeys.OPERATION_DIRECTION, MotorParameterKeys.DIR_WITHDRAW);
        boolean place = MotorParameterKeys.DIR_PLACE_FROM_CURSOR.equalsIgnoreCase(direction);
        boolean pickup = MotorParameterKeys.DIR_PICKUP_TO_CURSOR.equalsIgnoreCase(direction);
        boolean half = MotorParameterKeys.DIR_PICKUP_HALF.equalsIgnoreCase(direction);
        boolean putBack = MotorParameterKeys.DIR_RETURN_ONE.equalsIgnoreCase(direction);
        boolean withdraw = MotorParameterKeys.DIR_WITHDRAW.equalsIgnoreCase(direction)
            || MotorParameterKeys.DIR_SHIFT_TRANSFER.equalsIgnoreCase(direction);
        int mode = parseInt(params.getOrDefault(MotorParameterKeys.CLICK_MODE, "0"), -1);
        int button = parseInt(params.getOrDefault(MotorParameterKeys.CLICK_BUTTON, "0"), -1);
        boolean placing = place || MotorParameterKeys.DIR_PLACE_IN_SLOT.equals(direction)
            || MotorParameterKeys.DIR_SPLIT_TO_PLAYER.equals(direction);
        int slot = parseInt(params.get(placing ? MotorParameterKeys.TARGET_SLOT : MotorParameterKeys.SOURCE_SLOT), -1);
        if (mode == 4 || slot == -999) {
            return rejectPrecheck(MotorReasonCodes.FORBIDDEN_DROP_ACTION, "禁止丢弃或点击窗口外部", null);
        }
        if ((!placing && params.containsKey(MotorParameterKeys.TARGET_SLOT))
            || (placing && params.containsKey(MotorParameterKeys.SOURCE_SLOT))) {
            return rejectPrecheck(MotorReasonCodes.INVALID_PARAMETERS, "当前点击模式不能保证指定额外槽号", null);
        }
        WindowLayout layout = playerController.windowTransport().flatMap(WindowTransport::mappedLayout).orElse(null);
        if (MappedSlotOperation.insert(direction)) {
            if (layout == null || mode != 0 || !MappedSlotOperation.eligible(playerController,
                session, layout, direction, slot, parseItemKey(params),
                parseLong(params.get(MotorParameterKeys.EXPECTED_DELTA_UNITS), -1),
                parseInt(params.get(placing ? "playerSlot" : "inputSlot"), -1), button,
                parseLong(params.get("targetBeforeUnits"), -1))) {
                return rejectPrecheck(MotorReasonCodes.INVALID_PARAMETERS, "无法核实背包来源或设备输入格", null);
            }
            return precheckWorldBlockAction(request);
        }
        if (layout != null && !(pickup && layout.outputs().containsValue(slot)
            || place && Integer.valueOf(playerController.playerWindowSlot(session.windowId(),slot)).equals(layout.backpack().get(slot)))) {
            return rejectPrecheck(MotorReasonCodes.INVALID_PARAMETERS, "只能从指定输出格取出并放入背包", null);
        }
        if (StorageSlotOperation.handled(direction)) {
            ItemKey key = parseItemKey(params);
            long expected = parseLong(params.get(MotorParameterKeys.EXPECTED_DELTA_UNITS), -1);
            if (key == null || mode != 0 || !StorageSlotOperation.eligible(playerController,session,direction,
                slot,button,key,expected)) return rejectPrecheck(MotorReasonCodes.INVALID_PARAMETERS, "储物输入输出槽或容器状态不符",null);
            return precheckWorldBlockAction(request);
        }
        if (slot < 0 || (!place && !pickup && !withdraw && !half && !putBack)
            || mode != (withdraw ? 1 : 0) || button != (half || putBack ? 1 : 0)) {
            return rejectPrecheck(MotorReasonCodes.INVALID_PARAMETERS, "无效的槽号、点击方向或点击模式", null);
        }
        ItemKey item = parseItemKey(params);
        long units = parseLong(params.get(MotorParameterKeys.EXPECTED_DELTA_UNITS), -1);
        if (item == null || units <= 0) {
            return rejectPrecheck(MotorReasonCodes.INVALID_PARAMETERS, "缺少精确物品身份或数量", null);
        }
        SlotSnapshot cursor = playerController.readCursorSlot();
        if (putBack) {
            SlotSnapshot source = findSlot(session.containerSlots(), slot);
            if (!session.canReturnTo(slot, cursor) || units != 1 || cursor.count() <= 1 || cursor.count() > 64
                || !cursor.itemKey().filter(item::equals).isPresent() || source == null
                || !item.equals(source.itemKey().orElse(item)) || source.count() > 64 - cursor.count()) {
                return rejectPrecheck(MotorReasonCodes.CURSOR_MISMATCH, "只能将已核实的持物逐件放回原槽", null);
            }
        } else if (place) {
            if (slot < 9 && playerController.windowTransport().isPresent() && !session.returningCarrier(slot)) {
                return rejectPrecheck("PROTECTED_STACK", "不能把普通收货放入快捷栏", null);
            }
            if (!session.ownsCursor(cursor) || !matchesStack(cursor, item, units)) {
                return rejectPrecheck(MotorReasonCodes.CURSOR_MISMATCH, "光标与上一次已确认拾取不符", null);
            }
            SlotSnapshot target = findSlot(session.playerSlots(), slot);
            int mapped = playerController.playerWindowSlot(session.windowId(), slot);
            long before = parseLong(params.getOrDefault("targetBeforeUnits", "0"), -1);
            if (before < 0 || before > 64 - units || target == null
                || (before == 0 ? target.presence() != SlotPresence.EMPTY : layout != null || !matchesStack(target, item, before))
                || mapped < 0
                || findSlot(session.containerSlots(), mapped) != null) {
                return rejectPrecheck(MotorReasonCodes.INVALID_PARAMETERS, "背包目标格与预留不符或无法映射到当前窗口", null);
            }
        } else {
            if (isCursorUnsafe(cursor) || isCursorUnsafe(session.cursorSlot())) {
                return rejectPrecheck(MotorReasonCodes.CURSOR_OCCUPIED, "光标非空或状态未知", null);
            }
            SlotSnapshot source = findSlot(session.containerSlots(), slot);
            if (half ? source == null || source.count() > 64 || !source.itemKey().filter(item::equals).isPresent()
                || units != (source.count() + 1) / 2 : !matchesStack(source, item, units)) {
                return rejectPrecheck(MotorReasonCodes.SOURCE_MUTATION_CONFLICT, "来源槽物品或整堆数量与请求不符", null);
            }
            // Do not acquire a stack when there is no available backpack destination.
            if (session.playerSlots().stream().noneMatch(s -> s.presence() == SlotPresence.EMPTY)) {
                return rejectPrecheck(MotorReasonCodes.INVENTORY_FULL, "背包没有已确认的空槽", null);
            }
        }
        return precheckWorldBlockAction(request);
    }

    private static SlotSnapshot findSlot(List<SlotSnapshot> slots, int index) {
        for (SlotSnapshot slot : slots) {
            if (slot.slotIndex() == index) {
                return slot;
            }
        }
        return null;
    }

    private static boolean matchesStack(SlotSnapshot slot, ItemKey item, long units) {
        return slot != null && slot.presence() == SlotPresence.OCCUPIED && slot.count() == units
            && slot.itemKey().filter(item::equals).isPresent();
    }

    private MotorPrecheckResult precheckCloseContainer(AtomicCommand request) {
        MotorPrecheckResult checked = precheckWindow(request);
        if (!checked.feasible()) {
            return checked;
        }
        if (isCursorUnsafe(playerController.readCursorSlot()) || isCursorUnsafe(windowVerifier.activeSession().get().cursorSlot())) {
            return rejectPrecheck(MotorReasonCodes.CURSOR_OCCUPIED, "拒绝关闭持物或光标状态未知的窗口", null);
        }
        return checked;
    }

    private MotorPrecheckResult precheckAtomicTransfer(AtomicCommand request) {
        if (nativeHand(request.parameters)) {
            MotorPrecheckResult checked = precheckWindow(request);
            if (!checked.feasible()) return checked;
            ItemKey item = parseItemKey(request.parameters);
            SlotSnapshot cursor = playerController.readCursorSlot();
            ContainerSessionState session = windowVerifier.activeSession().get();
            boolean filling = "FILL_CARRIER".equals(request.parameters.get(MotorParameterKeys.OPERATION_DIRECTION));
            if (item == null || !(filling ? "1000" : "1").equals(request.parameters.get(MotorParameterKeys.EXPECTED_DELTA_UNITS))
                || !"ae2_terminal".equals(request.parameters.get(MotorParameterKeys.ADAPTER_ID))
                || !"CUSTOM_PACKET_ADAPTER".equals(request.parameters.get(MotorParameterKeys.PROTOCOL_TYPE))
                || !playerController.windowTransport().filter(t -> t.networkWindow()
                    && (filling ? t.canFill(request.parameters) : t.canTakeOne(item))).isPresent()
                || !SlotDeltaVerifier.validCursor(cursor) || cursor.count() >= 64
                || filling && (!session.ownsCursor(cursor) || cursor.count() != 1)
                || !filling && cursor.count() > 0 && (!session.ownsCursor(cursor) || !cursor.itemKey().filter(item::equals).isPresent())
                || session.playerSlots().stream().noneMatch(s -> s.presence() == SlotPresence.EMPTY)) {
                return rejectPrecheck(MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH,"终端、临时持物或背包空格无法核实",null);
            }
            return precheckWorldBlockAction(request);
        }
        if (isCursorUnsafe(playerController.readCursorSlot())) {
            return rejectPrecheck(MotorReasonCodes.CURSOR_OCCUPIED, "光标非空或未知，禁止切换目标", null);
        }
        ProtocolChannelType protocol = ProtocolChannelType.parseOrDefault(
            request.parameters.get(MotorParameterKeys.PROTOCOL_TYPE), ProtocolChannelType.CUSTOM_PACKET_ADAPTER);
        if (protocol == ProtocolChannelType.VANILLA_CONTAINER_S32) {
            return rejectPrecheck(MotorReasonCodes.PROTOCOL_UNSUPPORTED, "标准点击必须逐次申请许可", null);
        }
        MotorPrecheckResult adapter = precheckCustomAdapter(request.parameters, protocol);
        if (!adapter.feasible()) {
            return adapter;
        }
        if (parseItemKey(request.parameters) == null
            || parseLong(request.parameters.get(MotorParameterKeys.EXPECTED_DELTA_UNITS), -1L) <= 0
            || (request.parameters.containsKey(MotorParameterKeys.EXPECTED_FLUID_REGISTRY)
                && (protocol != ProtocolChannelType.DIRECT_BLOCK_INTERACTION || !playerController.blockTransfers().isPresent()))
            || !SlotDeltaVerifier.completeInventory(playerController.readPlayerInventorySlots())) {
            return rejectPrecheck(MotorReasonCodes.INVALID_PARAMETERS, "物品、数量或背包基线不完整", null);
        }
        if (protocol == ProtocolChannelType.CUSTOM_PACKET_ADAPTER) {
            MotorPrecheckResult checked = precheckWindow(request);
            if (!checked.feasible() || isCursorUnsafe(windowVerifier.activeSession().get().cursorSlot())) {
                return checked.feasible() ? rejectPrecheck(MotorReasonCodes.CURSOR_OCCUPIED, "基线光标非空", null) : checked;
            }
            if (ExactSlotTransfer.requested(request.parameters)) {
                ContainerSessionState session = windowVerifier.activeSession().get();
                if (!ExactSlotTransfer.matchesBaseline(request, session,
                    playerController.backingSlots(session.windowId(), session.targetRef()))) {
                    return rejectPrecheck(MotorReasonCodes.SOURCE_MUTATION_CONFLICT, "来源、目标或窗口映射已变化", null);
                }
            }
            if (request.parameters.containsKey(MotorParameterKeys.SOURCE_SLOT)) {
                int slot = parseInt(request.parameters.get(MotorParameterKeys.SOURCE_SLOT), -1);
                SlotSnapshot source = findSlot(windowVerifier.activeSession().get().containerSlots(), slot);
                if (!matchesStack(source, parseItemKey(request.parameters),
                    parseLong(request.parameters.get(MotorParameterKeys.EXPECTED_DELTA_UNITS), -1L))) {
                    return rejectPrecheck(MotorReasonCodes.SOURCE_MUTATION_CONFLICT, "来源槽不匹配", null);
                }
            }
            return precheckWorldBlockAction(request);
        }
        if (windowVerifier.activeSession().isPresent() || playerController.currentOpenWindowId() != 0) {
            return rejectPrecheck(MotorReasonCodes.WINDOW_CONFLICT, "当前窗口未关闭，禁止操作其他方块", null);
        }
        if (MotorParameterKeys.DIR_DIRECT_EXTRACT.equalsIgnoreCase(request.parameters.get(MotorParameterKeys.OPERATION_DIRECTION))
            && !request.parameters.containsKey(MotorParameterKeys.EXPECTED_FLUID_REGISTRY)) {
            ItemKey item = parseItemKey(request.parameters);
            boolean restricted = "true".equals(request.parameters.get("restrictMerges"));
            for (SlotSnapshot row : playerController.readPlayerInventorySlots()) {
                if ((row.slotIndex() < 9 || restricted) && row.count() < 64 && row.itemKey().filter(item::equals).isPresent()
                    && row.count() != parseLong(request.parameters.get("mergeBefore." + row.slotIndex()), -1)) {
                    return rejectPrecheck("PROTECTED_STACK", "原生取物可能改变未授权的物品堆，请先核对第 "
                        + (row.slotIndex() + 1) + " 格", null);
                }
            }
        }
        Optional<MotorPlayerController.DirectStorageSnapshot> storage =
            playerController.readDirectBlockStorage(request.target.position());
        if (playerController.blockTransfers().isPresent()) {
            String refusal = playerController.blockTransfers().get().refusal(request.target, request.parameters);
            if (refusal != null) return rejectPrecheck(MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH, refusal, null);
        }
        if (!storage.isPresent() || (storage.get().itemSlots().isEmpty() && storage.get().fluidSlots().isEmpty())
            || !SlotDeltaVerifier.sameSlots(storage.get().itemSlots(), storage.get().itemSlots())) {
            return rejectPrecheck(MotorReasonCodes.WINDOW_BASELINE_NOT_SYNCED, "没有可核对的设备基线", null);
        }
        return precheckWorldBlockAction(request);
    }

    private static boolean portable(AtomicCommand request) {
        return "storage.portable".equals(request.target.resourceKey().namespace())
            && request.target.endpointId().filter("held"::equals).isPresent();
    }

    private MotorPrecheckResult precheckWorldBlockAction(AtomicCommand request) {
        if (portable(request) && request.container.isPresent()
            && playerController.windowTransport().filter(t -> t.networkWindow()
                && t.matches(request.container.get().windowId(),request.target)).isPresent()) {
            return new MotorPrecheckResult(true, "", "手持设备已核对", Collections.emptyMap());
        }
        BlockPos3 target = request.target.position();
        MotorWorldTopology topology = playerController.captureTopologySnapshot(target, 2);
        BlockFace preferredFace = parseFace(request.parameters.get(MotorParameterKeys.INTERACT_FACE));
        double reach = playerController.effectiveReach(request.parameters);
        ReachabilityAnalyzer.ReachabilityReport reachReport = reachabilityAnalyzer.evaluateDirectInteraction(
            topology,
            playerController.playerFeet(),
            playerController.playerEyePosition(),
            target,
            preferredFace,
            reach,
            false);
        if (!reachReport.reachableNow()) {
            return new MotorPrecheckResult(
                false,
                reachReport.reasonCode(),
                reachReport.message(),
                reachReport.toMeasuredValues());
        }
        return new MotorPrecheckResult(true, "", reachReport.message(), reachReport.toMeasuredValues());
    }

    private MotorPrecheckResult precheckCustomAdapter(Map<String, String> parameters, ProtocolChannelType protocol) {
        String adapterId = parameters.getOrDefault(MotorParameterKeys.ADAPTER_ID, "");
        ProtocolAdapter adapter = protocolAdapters.get(adapterId);
        if (adapter == null || !adapter.isAvailable()) {
            return rejectPrecheck(
                MotorReasonCodes.ADAPTER_UNAVAILABLE,
                "Protocol adapter '" + adapterId + "' is not available",
                null);
        }
        if (!playerController.supportsProtocolAdapter(adapterId) || adapter.protocolType() != protocol
            || !adapter.isPathVerified(parameters)) {
            return rejectPrecheck(
                MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH,
                "Unverified custom protocol path disabled by default for adapter '" + adapterId + "'",
                null);
        }
        return new MotorPrecheckResult(true, "", "Adapter path verified", Collections.<String, String>emptyMap());
    }

    // --- Atomic Dispatches ---

    private MotorExecutionReport dispatchOpenContainer(AtomicCommand command, long now) {
        BlockPos3 target = command.target.position();
        MotorWorldTopology topology = portable(command) ? null : playerController.captureTopologySnapshot(target, 2);
        BlockFace preferredFace = parseFace(command.parameters.get(MotorParameterKeys.INTERACT_FACE));
        double reach = playerController.effectiveReach(command.parameters);
        boolean requireLid = true;
        boolean forceSneak = parseBoolean(command.parameters.get(MotorParameterKeys.FORCE_SNEAK), false);

        ReachabilityAnalyzer.ReachabilityReport reachReport = portable(command) ? null : reachabilityAnalyzer.evaluateDirectInteraction(
            topology,
            playerController.playerFeet(),
            playerController.playerEyePosition(),
            target,
            preferredFace,
            reach,
            requireLid);
        if (reachReport != null && (!reachReport.reachableNow() || !reachReport.selectedFace().isPresent())) {
            return immediateReport(
                command,
                ActionOutcomeState.NOT_SENT,
                reachReport.reasonCode(),
                reachReport.message(),
                0L,
                now);
        }

        long timeoutMs = parseLong(command.parameters.get(MotorParameterKeys.RECEIPT_TIMEOUT_MS), DEFAULT_RECEIPT_TIMEOUT_MS);
        long deadline = deadline(now, timeoutMs);
        String expectedType = command.parameters.getOrDefault(MotorParameterKeys.EXPECTED_CONTAINER_TYPE, "");
        List<SlotSnapshot> inventory;
        SlotSnapshot cursor;
        try {
            inventory = playerController.readPlayerInventorySlots();
            cursor = playerController.readCursorSlot();
        } catch (RuntimeException failure) {
            return immediateReport(command, ActionOutcomeState.NOT_SENT, MotorReasonCodes.WINDOW_BASELINE_NOT_SYNCED,
                "开窗前读取背包或光标失败：" + failure.getClass().getSimpleName(), 0L, now);
        }
        if (!SlotDeltaVerifier.completeInventory(inventory) || isCursorUnsafe(cursor)) {
            return immediateReport(command, ActionOutcomeState.NOT_SENT, MotorReasonCodes.WINDOW_BASELINE_NOT_SYNCED,
                "开窗前背包基线不完整或光标不为空", 0L, now);
        }
        long expectedSeq = windowVerifier.nextOpenSequence();
        FourFactorWindowVerifier.PendingOpenExpectation expectation = new FourFactorWindowVerifier.PendingOpenExpectation(
            command.actionId,
            command.taskId,
            command.generation,
            command.target,
            expectedType,
            expectedSeq,
            now,
            deadline);

        pendingOperation = new PendingAtomicOperation(
            command,
            ProtocolChannelType.VANILLA_CONTAINER_S32,
            "vanilla",
            -1,
            -1L,
            null,
            null,
            Collections.<SlotSnapshot>emptyList(),
            inventory,
            cursor,
            Collections.<FluidSlotSnapshot>emptyList(),
            now, deadline);

        // Arm only after all game reads succeeded and the corresponding operation exists.
        windowVerifier.armPendingOpen(expectation);
        try {
            playerController.windowTransport().ifPresent(t -> t.prepareOpen(command.target,command.parameters));
            playerController.sendOpenContainerRightClick(target, reachReport == null ? null : reachReport.selectedFace().get(), forceSneak);
        } catch (WindowTransport.NotSent refused) {
            windowVerifier.clearPendingOpen();
            return settlePending(ActionOutcomeState.NOT_SENT, "OPEN_CANCELLED", refused.getMessage(),
                0L, false, clock.monotonicNanos());
        } catch (RuntimeException ex) {
            windowVerifier.clearPendingOpen();
            return settlePending(
                ActionOutcomeState.UNKNOWN,
                MotorReasonCodes.SEND_ERROR_UNKNOWN,
                "Exception while sending open-container right click: " + ex.getClass().getSimpleName(),
                0L,
                false,
                clock.monotonicNanos());
        }

        return immediateReport(
            command,
            ActionOutcomeState.PENDING,
            MotorReasonCodes.WINDOW_OPEN_PENDING,
            "Open-container packet sent; awaiting 4-factor window binding and baseline sync",
            0L,
            now);
    }

    private MotorExecutionReport dispatchContainerClick(AtomicCommand command, long now) {
        String bindingError = windowVerifier.verifyActiveBinding(
            command.container.orElse(null),
            command.taskId,
            command.target,
            playerController.currentOpenWindowId(),
            playerController.currentOpenContainerType());
        if (!bindingError.isEmpty()) {
            return immediateReport(
                command,
                ActionOutcomeState.NOT_SENT,
                bindingError,
                "Four-factor window verification failed before click: " + bindingError,
                0L,
                now);
        }

        ContainerSessionState session = windowVerifier.activeSession().get();
        if (!session.isBaselineSynced()) {
            return immediateReport(
                command,
                ActionOutcomeState.NOT_SENT,
                MotorReasonCodes.WINDOW_BASELINE_NOT_SYNCED,
                "Container baseline not synced before click",
                0L,
                now);
        }

        int clickMode = parseInt(command.parameters.get(MotorParameterKeys.CLICK_MODE), 0);
        int slotIndex = parseInt(command.parameters.get(MotorParameterKeys.SOURCE_SLOT), -1);
        int targetSlot = parseInt(command.parameters.get(MotorParameterKeys.TARGET_SLOT), -1);
        String direction = command.parameters.getOrDefault(
            MotorParameterKeys.OPERATION_DIRECTION,
            MotorParameterKeys.DIR_WITHDRAW);
        int clickSlot = slotIndex;
        if (MotorParameterKeys.DIR_PLACE_FROM_CURSOR.equalsIgnoreCase(direction) || MotorParameterKeys.DIR_SPLIT_TO_PLAYER.equals(direction)) {
            clickSlot = playerController.playerWindowSlot(session.windowId(), targetSlot);
        } else if (MotorParameterKeys.DIR_PLACE_IN_SLOT.equals(direction)) {
            clickSlot = targetSlot;
        } else if (MotorParameterKeys.DIR_PICKUP_CARRIER.equals(direction) || MotorParameterKeys.DIR_PICKUP_PLAYER.equals(direction)
            || MotorParameterKeys.DIR_PICKUP_FOR_SPLIT.equals(direction)) {
            clickSlot = playerController.playerWindowSlot(session.windowId(),slotIndex);
        }
        if (clickSlot < 0 || (targetSlot >= 0 && MotorParameterKeys.DIR_PLACE_FROM_CURSOR.equalsIgnoreCase(direction)
            && findSlot(session.containerSlots(), clickSlot) != null)) {
            return immediateReport(command, ActionOutcomeState.NOT_SENT, MotorReasonCodes.INVALID_PARAMETERS,
                "窗口槽号失效", 0L, now);
        }
        int button = parseInt(command.parameters.get(MotorParameterKeys.CLICK_BUTTON), 0);

        List<SlotSnapshot> beforeContainer = playerController.readContainerSlots(session.windowId());
        List<SlotSnapshot> beforePlayer = playerController.readPlayerInventorySlots();
        SlotSnapshot beforeCursor = playerController.readCursorSlot();

        SlotDeltaVerifier.TransferExpectation expectation = new SlotDeltaVerifier.TransferExpectation(
            direction,
            slotIndex >= 0 ? Integer.valueOf(slotIndex) : null,
            targetSlot >= 0 ? Integer.valueOf(targetSlot) : null,
            parseItemKey(command.parameters),
            parseLong(command.parameters.get(MotorParameterKeys.EXPECTED_DELTA_UNITS), 1L),
            parseLong(command.parameters.getOrDefault("targetBeforeUnits", "0"), -1));

        long timeoutMs = parseLong(command.parameters.get(MotorParameterKeys.RECEIPT_TIMEOUT_MS), DEFAULT_RECEIPT_TIMEOUT_MS);
        long deadline = deadline(now, timeoutMs);

        pendingOperation = new PendingAtomicOperation(
            command,
            ProtocolChannelType.VANILLA_CONTAINER_S32,
            "vanilla",
            session.windowId(),
            session.openSequence(),
            session.sessionId(),
            expectation,
            beforeContainer,
            beforePlayer,
            beforeCursor,
            Collections.<FluidSlotSnapshot>emptyList(),
            now, deadline);
        session.setInFlightClickActionId(command.actionId);

        try {
            if (MotorParameterKeys.DIR_RETURN_INPUT.equals(direction)) {
                pendingOperation.internalBefore = playerController.windowTransport().get().internalCount(parseItemKey(command.parameters));
            }
            short actionNumber = playerController.sendWindowClick(session.windowId(), clickSlot, button, clickMode);
            pendingOperation.actionNumber = actionNumber;
            pendingOperation.hasActionNumber = true;
        } catch (WindowTransport.NotSent refused) {
            return settlePending(ActionOutcomeState.NOT_SENT, "SLOT_REFUSED", refused.getMessage(),
                0L, false, clock.monotonicNanos());
        } catch (RuntimeException ex) {
            return settlePending(
                ActionOutcomeState.UNKNOWN,
                MotorReasonCodes.SEND_ERROR_UNKNOWN,
                "Exception while sending container click (send boundary ambiguous): " + ex.getClass().getSimpleName(),
                0L,
                false,
                clock.monotonicNanos());
        }

        return new MotorExecutionReport(
            command.actionId,
            ActionOutcomeState.PENDING,
            MotorReasonCodes.PENDING_CONFIRMATION,
            "Container click dispatched; awaiting protocol confirmation",
            0L,
            session.sessionId(),
            combineSnapshots(beforeContainer, beforePlayer, beforeCursor),
            Collections.<SlotSnapshot>emptyList(),
            command.affectedResources(),
            false,
            now);
    }

    private MotorExecutionReport dispatchCloseContainer(AtomicCommand command, long now) {
        String bindingError = windowVerifier.verifyActiveBinding(
            command.container.orElse(null),
            command.taskId,
            command.target,
            playerController.currentOpenWindowId(),
            playerController.currentOpenContainerType());
        if (!bindingError.isEmpty()) {
            return immediateReport(
                command,
                ActionOutcomeState.NOT_SENT,
                bindingError,
                "Refusing to close unowned or mismatched container: " + bindingError,
                0L,
                now);
        }
        SlotSnapshot cursor = playerController.readCursorSlot();
        if (isCursorUnsafe(cursor)) {
            return immediateReport(
                command,
                ActionOutcomeState.NOT_SENT,
                MotorReasonCodes.CURSOR_OCCUPIED,
                "Refusing to close container while cursor holds an item",
                0L,
                now);
        }

        ContainerSessionState session = windowVerifier.activeSession().get();
        int windowId = session.windowId();
        ContainerSessionId closingId = session.sessionId();

        try {
            playerController.sendCloseWindow(windowId);
        } catch (RuntimeException ex) {
            windowVerifier.invalidateActiveSession();
            return immediateReport(
                command,
                ActionOutcomeState.UNKNOWN,
                MotorReasonCodes.SEND_ERROR_UNKNOWN,
                "Exception while sending C0DPacketCloseWindow: " + ex.getClass().getSimpleName(),
                0L,
                clock.monotonicNanos());
        }

        // Invalidate even if the local transition is ambiguous. A successful send alone is insufficient.
        windowVerifier.invalidateActiveSession();
        if (playerController.currentOpenWindowId() != 0 || isCursorUnsafe(playerController.readCursorSlot())) {
            return immediateReport(command, ActionOutcomeState.UNKNOWN, MotorReasonCodes.WINDOW_CHANGED,
                "关窗后未核实窗口及光标状态", 0L, clock.monotonicNanos());
        }
        recordContainerEvent(
            DiagSeverity.INFO,
            MotorReasonCodes.WINDOW_CLOSED,
            "Closed motor-owned container windowId=" + windowId + " and invalidated " + closingId,
            command,
            windowId);

        return new MotorExecutionReport(
            command.actionId,
            ActionOutcomeState.CONFIRMED,
            MotorReasonCodes.WINDOW_CLOSED,
            "Container closed cleanly",
            1L,
            null,
            Collections.<SlotSnapshot>emptyList(),
            Collections.<SlotSnapshot>emptyList(),
            command.affectedResources(),
            false,
            clock.monotonicNanos());
    }

    private MotorExecutionReport dispatchAtomicTransfer(AtomicCommand command, long now) {
        ProtocolChannelType protocol = ProtocolChannelType.parseOrDefault(
            command.parameters.get(MotorParameterKeys.PROTOCOL_TYPE),
            ProtocolChannelType.CUSTOM_PACKET_ADAPTER);

        String adapterId = command.parameters.getOrDefault(MotorParameterKeys.ADAPTER_ID, "");
        ProtocolAdapter adapter = protocolAdapters.get(adapterId);
        if (adapter == null || !adapter.isAvailable()) {
            return immediateReport(
                command,
                ActionOutcomeState.NOT_SENT,
                MotorReasonCodes.ADAPTER_UNAVAILABLE,
                "Adapter unavailable: " + adapterId,
                0L,
                now);
        }
        if (!adapter.isPathVerified(command.parameters)) {
            return immediateReport(
                command,
                ActionOutcomeState.NOT_SENT,
                MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH,
                "Unverified protocol path disabled by default: " + adapterId,
                0L,
                now);
        }

        long timeoutMs = parseLong(command.parameters.get(MotorParameterKeys.RECEIPT_TIMEOUT_MS), DEFAULT_RECEIPT_TIMEOUT_MS);
        long deadline = deadline(now, timeoutMs);

        if (protocol == ProtocolChannelType.DIRECT_BLOCK_INTERACTION) {
            BlockPos3 target = command.target.position();
            BlockFace face = parseFace(command.parameters.get(MotorParameterKeys.INTERACT_FACE));
            if (face == null) {
                MotorWorldTopology topology = playerController.captureTopologySnapshot(target, 2);
                ReachabilityAnalyzer.ReachabilityReport reach = reachabilityAnalyzer.evaluateDirectInteraction(
                    topology,
                    playerController.playerFeet(),
                    playerController.playerEyePosition(),
                    target,
                    null,
                    playerController.effectiveReach(command.parameters),
                    false);
                if (!reach.reachableNow() || !reach.selectedFace().isPresent()) {
                    return immediateReport(command, ActionOutcomeState.NOT_SENT, reach.reasonCode(), reach.message(), 0L, now);
                }
                face = reach.selectedFace().get();
            }

            Optional<MotorPlayerController.DirectStorageSnapshot> beforeStorage = playerController.readDirectBlockStorage(target);
            if (!beforeStorage.isPresent() || (beforeStorage.get().itemSlots().isEmpty() && beforeStorage.get().fluidSlots().isEmpty())) {
                return immediateReport(command, ActionOutcomeState.NOT_SENT, MotorReasonCodes.WINDOW_BASELINE_NOT_SYNCED,
                    "发送前设备基线失效", 0L, now);
            }
            List<SlotSnapshot> beforeTargetSlots = beforeStorage.get().itemSlots();
            List<FluidSlotSnapshot> beforeFluids = beforeStorage.get().fluidSlots();
            List<SlotSnapshot> beforePlayer = playerController.readPlayerInventorySlots();
            SlotSnapshot beforeCursor = playerController.readCursorSlot();

            pendingOperation = new PendingAtomicOperation(
                command,
                ProtocolChannelType.DIRECT_BLOCK_INTERACTION,
                adapterId,
                0,
                0L,
                null,
                null,
                beforeTargetSlots,
                beforePlayer,
                beforeCursor,
                beforeFluids,
                now, deadline);

            try {
                playerController.sendDirectBlockInteraction(adapterId, target, face, command.parameters);
            } catch (WindowTransport.NotSent ex) {
                return settlePending(ActionOutcomeState.NOT_SENT, "BLOCK_REFUSED", ex.getMessage(), 0L, false, clock.monotonicNanos());
            } catch (RuntimeException ex) {
                return settlePending(
                    ActionOutcomeState.UNKNOWN,
                    MotorReasonCodes.SEND_ERROR_UNKNOWN,
                    "Exception sending direct block interaction: " + ex.getClass().getSimpleName(),
                    0L,
                    false,
                    clock.monotonicNanos());
            }

            return immediateReport(
                command,
                ActionOutcomeState.PENDING,
                MotorReasonCodes.PENDING_CONFIRMATION,
                "Direct block interaction sent via " + adapterId + "; awaiting server inventory & target sync",
                0L,
                now);
        }

        // Type B: Custom packet container transfer (AE2 / MUI / NEI)
        String bindingError = windowVerifier.verifyActiveBinding(
            command.container.orElse(null),
            command.taskId,
            command.target,
            playerController.currentOpenWindowId(),
            playerController.currentOpenContainerType());
        if (!bindingError.isEmpty()) {
            return immediateReport(
                command,
                ActionOutcomeState.NOT_SENT,
                bindingError,
                "Window binding verification failed for custom transfer: " + bindingError,
                0L,
                now);
        }

        ContainerSessionState session = windowVerifier.activeSession().get();
        List<SlotSnapshot> beforeCont = playerController.readContainerSlots(session.windowId());
        List<SlotSnapshot> beforePlayer = playerController.readPlayerInventorySlots();
        SlotSnapshot beforeCursor = playerController.readCursorSlot();

        pendingOperation = new PendingAtomicOperation(
            command,
            ProtocolChannelType.CUSTOM_PACKET_ADAPTER,
            adapterId,
            session.windowId(),
            session.openSequence(),
            session.sessionId(),
            null,
            beforeCont,
            beforePlayer,
            beforeCursor,
            Collections.<FluidSlotSnapshot>emptyList(),
            now, deadline);
        session.setInFlightClickActionId(command.actionId);

        try {
            playerController.sendCustomProtocolTransfer(
                adapterId,
                session.windowId(),
                command.target,
                command.parameters);
        } catch (WindowTransport.NotSent refused) {
            return settlePending(ActionOutcomeState.NOT_SENT, "NATIVE_REFUSED", refused.getMessage(), 0L, false, clock.monotonicNanos());
        } catch (RuntimeException ex) {
            return settlePending(
                ActionOutcomeState.UNKNOWN,
                MotorReasonCodes.SEND_ERROR_UNKNOWN,
                "Exception sending custom protocol transfer: " + ex.getClass().getSimpleName(),
                0L,
                false,
                clock.monotonicNanos());
        }

        return immediateReport(
            command,
            ActionOutcomeState.PENDING,
            MotorReasonCodes.PENDING_CONFIRMATION,
            "Custom protocol transfer dispatched via " + adapterId + "; awaiting server state & slot delta sync",
            0L,
            now);
    }

    // --- Settlement & Diagnostics Helpers ---

    private MotorExecutionReport settlePending(
        ActionOutcomeState state,
        String reasonCode,
        String message,
        long verifiedUnits,
        boolean unrelatedMutationObserved,
        long now) {
        if (pendingOperation == null) {
            return null;
        }
        List<SlotSnapshot> afterCont = pendingOperation.boundWindowId > 0
            ? playerController.readContainerSlots(pendingOperation.boundWindowId)
            : Collections.<SlotSnapshot>emptyList();
        List<SlotSnapshot> afterPlayer = playerController.readPlayerInventorySlots();
        SlotSnapshot afterCursor = playerController.readCursorSlot();
        return settlePendingWithSnapshots(
            state,
            reasonCode,
            message,
            verifiedUnits,
            unrelatedMutationObserved,
            afterCont,
            afterPlayer,
            afterCursor,
            now);
    }

    private MotorExecutionReport settlePendingWithSnapshots(
        ActionOutcomeState state,
        String reasonCode,
        String message,
        long verifiedUnits,
        boolean unrelatedMutationObserved,
        List<SlotSnapshot> afterCont,
        List<SlotSnapshot> afterPlayer,
        SlotSnapshot afterCursor,
        long now) {
        PendingAtomicOperation op = pendingOperation;
        if (op == null) {
            return null;
        }
        pendingOperation = null;
        if (op.protocolType == ProtocolChannelType.DIRECT_BLOCK_INTERACTION) {
            playerController.blockTransfers().ifPresent(BlockTransferTransport::reset);
        }
        if (state == ActionOutcomeState.UNKNOWN) {
            windowVerifier.invalidateActiveSession();
        }

        if (windowVerifier.activeSession().isPresent()
            && op.actionId.equals(windowVerifier.activeSession().get().inFlightClickActionId())) {
            ContainerSessionState session = windowVerifier.activeSession().get();
            session.setInFlightClickActionId(null);
            if (state == ActionOutcomeState.CONFIRMED && op.transferExpectation != null && afterCursor.count() > 0
                && MotorParameterKeys.DIR_SPLIT_TO_PLAYER.equals(op.transferExpectation.direction())) {
                session.confirmPlayerPickup(afterCursor, parseInt(op.command.parameters.get("playerSlot"), -1), -1);
            } else if (state == ActionOutcomeState.CONFIRMED && op.transferExpectation != null
                && op.transferExpectation.sourceSlot().isPresent() && afterCursor.count() > 0) {
                int origin = op.transferExpectation.sourceSlot().get();
                if (MotorParameterKeys.DIR_PICKUP_CARRIER.equals(op.transferExpectation.direction())) {
                    session.rememberCarrier(origin);
                }
                if (MotorParameterKeys.DIR_PICKUP_FOR_SPLIT.equals(op.transferExpectation.direction())) {
                    session.confirmPlayerPickup(afterCursor, origin, -1);
                } else if (MotorParameterKeys.DIR_PICKUP_PLAYER.equals(op.transferExpectation.direction())) {
                    session.confirmPlayerPickup(afterCursor, origin, parseInt(op.command.parameters.get("inputSlot"), -1));
                } else {
                    if (MotorParameterKeys.DIR_RETURN_INPUT.equals(op.transferExpectation.direction())) {
                        origin = playerController.backingSlots(session.windowId(),session.targetRef()).getOrDefault(1,-1);
                    }
                    session.confirmPickup(afterCursor, origin);
                }
            }
        }

        Set<ResourceKey> affected = state == ActionOutcomeState.CONFIRMED
            ? op.command.confirmedResources(op.beforePlayerSlots, afterPlayer)
            : op.command.affectedResources();
        List<SlotSnapshot> beforeAll = combineSnapshots(op.beforeContainerSlots, op.beforePlayerSlots, op.beforeCursor);
        List<SlotSnapshot> afterAll = combineSnapshots(afterCont, afterPlayer, afterCursor);

        Map<String, String> evidence = new LinkedHashMap<String, String>();
        evidence.put("openSequence", String.valueOf(op.boundOpenSequence));
        if (op.hasActionNumber) {
            evidence.put("actionNumber", String.valueOf(op.actionNumber));
        }
        evidence.put("state", state.name());
        evidence.put("verifiedUnits", String.valueOf(verifiedUnits));
        if (op.transferExpectation != null) {
            evidence.put("expectedUnits", String.valueOf(op.transferExpectation.expectedUnits()));
            evidence.put("expectedItem", describeItem(op.transferExpectation.expectedItem().orElse(null)));
            evidence.put("direction", op.transferExpectation.direction());
            op.transferExpectation.sourceSlot().ifPresent(i -> evidence.put("sourceSlot", i.toString()));
            op.transferExpectation.targetSlot().ifPresent(i -> evidence.put("targetSlot", i.toString()));
        }
        evidence.put("before.container", describeSlots(op.beforeContainerSlots));
        evidence.put("before.player", describeSlots(op.beforePlayerSlots));
        evidence.put("before.cursor", describeSlot(op.beforeCursor));
        evidence.put("after.container", describeSlots(afterCont));
        evidence.put("after.player", describeSlots(afterPlayer));
        evidence.put("after.cursor", describeSlot(afterCursor));
        recordContainerEvent(state == ActionOutcomeState.CONFIRMED ? DiagSeverity.INFO : DiagSeverity.WARN,
            reasonCode, message, op.command, op.boundWindowId, evidence);

        return new MotorExecutionReport(
            op.actionId,
            state,
            reasonCode,
            message,
            verifiedUnits,
            op.boundContainerSessionId,
            beforeAll,
            afterAll,
            affected,
            unrelatedMutationObserved,
            now);
    }

    private MotorExecutionReport immediateReport(
        AtomicCommand command,
        ActionOutcomeState state,
        String reasonCode,
        String message,
        long verifiedUnits,
        long now) {
        return new MotorExecutionReport(
            command.actionId,
            state,
            reasonCode,
            message,
            verifiedUnits,
            command.container.orElse(activeContainerSession().orElse(null)),
            Collections.<SlotSnapshot>emptyList(),
            Collections.<SlotSnapshot>emptyList(),
            command.affectedResources(),
            false,
            now);
    }

    private void recordContainerEvent(
        DiagSeverity severity,
        String reasonCode,
        String message,
        AtomicCommand command,
        int windowId) {
        recordContainerEvent(severity, reasonCode, message, command, windowId, Collections.emptyMap());
    }

    private static String describeItem(ItemKey item) {
        if (item == null) {
            return "UNKNOWN";
        }
        return item.registryName() + "@" + item.meta() + (item.equivalenceNbt().isPresent() ? "#NBT" : "");
    }

    private static String describeSlot(SlotSnapshot slot) {
        if (slot == null) {
            return "UNKNOWN";
        }
        return slot.slotIndex() + "=" + (slot.itemKey().isPresent()
            ? describeItem(slot.itemKey().get()) + "×" + slot.count() : slot.presence().name());
    }

    private static String describeSlots(List<SlotSnapshot> slots) {
        if (slots == null) {
            return "UNKNOWN";
        }
        StringBuilder facts = new StringBuilder();
        for (SlotSnapshot slot : slots) {
            if (facts.length() > 0) {
                facts.append(',');
            }
            facts.append(describeSlot(slot));
        }
        return facts.toString();
    }

    private void recordContainerEvent(DiagSeverity severity, String reasonCode, String message,
        AtomicCommand command, int windowId, Map<String, String> evidence) {
        if (diagnosticsSink == null) {
            return;
        }
        try {
            long seq = ++eventSeq;
            Map<String, String> details = new LinkedHashMap<String, String>();
            if (diagnosticsFailureType != null) {
                details.put("priorDiagnosticsFailure", diagnosticsFailureType);
                diagnosticsFailureType = null;
            }
            details.putAll(evidence);
            details.put("windowId", String.valueOf(windowId));
            if (command != null) {
                details.put("actionKind", command.kind.name());
                details.put("targetPos", command.target.position().toString());
            }
            DiagnosticsEvent.Builder builder = DiagnosticsEvent.builder(
                "motor-cont-" + seq,
                "platform-motor",
                DiagCategory.CONTAINER_OP,
                severity)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .reasonCode(reasonCode)
                .message(message)
                .details(details);
            if (command != null) {
                builder.sessionId(command.target.sessionId())
                    .dimensionId(command.target.dimensionId())
                    .taskId(command.taskId)
                    .taskGeneration(command.generation)
                    .actionId(command.actionId);
            }
            diagnosticsSink.record(builder.build());
        } catch (RuntimeException failure) {
            // The diagnostics sink may itself have failed. Keep input release independent of it.
            diagnosticsFailureType = failure.getClass().getSimpleName();
        }
    }

    private void recordExternalMutation(AtomicCommand command, List<String> summaries) {
        if (diagnosticsSink == null) {
            return;
        }
        try {
            long seq = ++eventSeq;
            Map<String, String> details = new LinkedHashMap<String, String>();
            if (diagnosticsFailureType != null) {
                details.put("priorDiagnosticsFailure", diagnosticsFailureType);
                diagnosticsFailureType = null;
            }
            details.put("targetPos", command.target.position().toString());
            details.put("mutations", String.join("; ", summaries));
            diagnosticsSink.record(DiagnosticsEvent.builder(
                "motor-ext-" + seq,
                "platform-motor",
                DiagCategory.EXTERNAL_MUTATION,
                DiagSeverity.INFO)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .sessionId(command.target.sessionId())
                .dimensionId(command.target.dimensionId())
                .taskId(command.taskId)
                .taskGeneration(command.generation)
                .actionId(command.actionId)
                .reasonCode("UNRELATED_SLOT_MUTATION")
                .message("Observed unrelated slot mutation while primary transfer verified cleanly")
                .details(details)
                .build());
        } catch (RuntimeException failure) {
            // The diagnostics sink may itself have failed. Keep input release independent of it.
            diagnosticsFailureType = failure.getClass().getSimpleName();
        }
    }

    private static MotorPrecheckResult rejectPrecheck(String reasonCode, String message, Map<String, String> measured) {
        return new MotorPrecheckResult(
            false,
            reasonCode,
            message,
            measured == null ? Collections.<String, String>emptyMap() : measured);
    }

    private static List<SlotSnapshot> combineSnapshots(
        List<SlotSnapshot> containerSlots,
        List<SlotSnapshot> playerSlots,
        SlotSnapshot cursor) {
        List<SlotSnapshot> out = new ArrayList<SlotSnapshot>();
        if (containerSlots != null) {
            containerSlots.stream().filter(Objects::nonNull).forEach(out::add);
        }
        if (playerSlots != null) {
            playerSlots.stream().filter(Objects::nonNull).forEach(out::add);
        }
        if (cursor != null) {
            out.add(cursor);
        }
        return out;
    }

    private static boolean isCursorUnsafe(SlotSnapshot cursor) {
        return !SlotSnapshot.empty(0).equals(cursor);
    }

    public static ItemKey parseItemKey(Map<String, String> params) {
        String reg = params.get(MotorParameterKeys.EXPECTED_ITEM_REGISTRY);
        if (reg == null || reg.trim().isEmpty()) {
            return null;
        }
        int meta = parseInt(params.getOrDefault(MotorParameterKeys.EXPECTED_ITEM_META, "0"), -1);
        String hash = params.get(MotorParameterKeys.EXPECTED_ITEM_NBT_HASH);
        String payload = params.get(MotorParameterKeys.EXPECTED_ITEM_NBT_PAYLOAD);
        if (meta < 0 || (hash == null) != (payload == null)
            || (hash != null && (hash.trim().isEmpty() || payload.trim().isEmpty()))) {
            return null;
        }
        return new ItemKey(reg, meta, hash == null ? null : new NbtDigest(hash, payload));
    }

    private static BlockFace parseFace(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return BlockFace.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static boolean validTimeout(String raw) {
        long value = parseLong(raw, -1L);
        return raw == null || (value > 0 && value <= MAX_RECEIPT_TIMEOUT_MS);
    }

    private static long parseLong(String raw, long fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static boolean parseBoolean(String raw, boolean fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        return Boolean.parseBoolean(raw.trim());
    }

    private static final class PendingAtomicOperation {

        final ActionId actionId;
        final AtomicCommand command;
        final ProtocolChannelType protocolType;
        final String adapterId;
        int boundWindowId;
        long boundOpenSequence;
        ContainerSessionId boundContainerSessionId;
        final SlotDeltaVerifier.TransferExpectation transferExpectation;
        final List<SlotSnapshot> beforeContainerSlots;
        final List<SlotSnapshot> beforePlayerSlots;
        final SlotSnapshot beforeCursor;
        final List<FluidSlotSnapshot> beforeFluids;
        final Map<Integer, SlotSnapshot> appliedSlots = new LinkedHashMap<>();
        long internalBefore = -1;
        final long receiptDeadlineNanos;
        long lastEvidenceNanos;
        boolean accepted;
        boolean hasActionNumber;
        short actionNumber;
        boolean awaitingResyncAfterS32Reject;
        long resyncDeadlineNanos;

        PendingAtomicOperation(
            AtomicCommand command,
            ProtocolChannelType protocolType,
            String adapterId,
            int boundWindowId,
            long boundOpenSequence,
            ContainerSessionId boundContainerSessionId,
            SlotDeltaVerifier.TransferExpectation transferExpectation,
            List<SlotSnapshot> beforeContainerSlots,
            List<SlotSnapshot> beforePlayerSlots,
            SlotSnapshot beforeCursor,
            List<FluidSlotSnapshot> beforeFluids,
            long startedAtNanos, long receiptDeadlineNanos) {
            this.actionId = command.actionId;
            this.command = command;
            this.protocolType = protocolType;
            this.adapterId = adapterId;
            this.boundWindowId = boundWindowId;
            this.boundOpenSequence = boundOpenSequence;
            this.boundContainerSessionId = boundContainerSessionId;
            this.transferExpectation = transferExpectation;
            this.beforeContainerSlots = beforeContainerSlots == null
                ? Collections.<SlotSnapshot>emptyList()
                : Collections.unmodifiableList(new ArrayList<SlotSnapshot>(beforeContainerSlots));
            this.beforePlayerSlots = beforePlayerSlots == null
                ? Collections.<SlotSnapshot>emptyList()
                : Collections.unmodifiableList(new ArrayList<SlotSnapshot>(beforePlayerSlots));
            this.beforeCursor = beforeCursor == null ? SlotSnapshot.unknown(0) : beforeCursor;
            this.beforeFluids = beforeFluids == null
                ? Collections.<FluidSlotSnapshot>emptyList()
                : Collections.unmodifiableList(new ArrayList<FluidSlotSnapshot>(beforeFluids));
            this.lastEvidenceNanos = startedAtNanos;
            this.receiptDeadlineNanos = receiptDeadlineNanos;
        }
    }
}
