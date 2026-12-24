package com.gtnhflow.platform.motor.container;

import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.motor.MotorReasonCodes;

/**
 * Enforces four-factor container window identity verification (specs/platform-motor.md §2, M01/M03):
 * <ol>
 *   <li>Server {@code windowId}</li>
 *   <li>Client monotonic {@code openSequence}</li>
 *   <li>{@code Container} type name</li>
 *   <li>Target device/block position identity</li>
 * </ol>
 *
 * <p>If the server reuses a {@code windowId} or the player opens a different window, motor
 * immediately relinquishes its binding and returns {@link ContainerHookDecision#PASS_THROUGH}
 * without clicking or closing the player's window.
 */
public final class FourFactorWindowVerifier {

    public static final class PendingOpenExpectation {

        private final ActionId actionId;
        private final TaskId taskId;
        private final TaskGeneration generation;
        private final TargetRef targetRef;
        private final String expectedContainerType;
        private final long expectedOpenSequence;
        private final long requestedAtMonotonicNanos;
        private final long deadlineMonotonicNanos;

        public PendingOpenExpectation(
            ActionId actionId,
            TaskId taskId,
            TaskGeneration generation,
            TargetRef targetRef,
            String expectedContainerType,
            long expectedOpenSequence,
            long requestedAtMonotonicNanos,
            long deadlineMonotonicNanos) {
            this.actionId = Objects.requireNonNull(actionId, "actionId");
            this.taskId = Objects.requireNonNull(taskId, "taskId");
            this.generation = Objects.requireNonNull(generation, "generation");
            this.targetRef = Objects.requireNonNull(targetRef, "targetRef");
            this.expectedContainerType = expectedContainerType == null ? "" : expectedContainerType.trim();
            this.expectedOpenSequence = expectedOpenSequence;
            this.requestedAtMonotonicNanos = requestedAtMonotonicNanos;
            this.deadlineMonotonicNanos = deadlineMonotonicNanos;
        }

        public ActionId actionId() {
            return actionId;
        }

        public TaskId taskId() {
            return taskId;
        }

        public TargetRef targetRef() {
            return targetRef;
        }

        public String expectedContainerType() {
            return expectedContainerType;
        }

        public long expectedOpenSequence() {
            return expectedOpenSequence;
        }

        public long requestedAtMonotonicNanos() {
            return requestedAtMonotonicNanos;
        }

        public long deadlineMonotonicNanos() {
            return deadlineMonotonicNanos;
        }
    }

    public static final class WindowOpenVerification {

        private final ContainerHookDecision decision;
        private final boolean boundMotorWindow;
        private final boolean previousBindingLost;
        private final String reasonCode;
        private final String message;
        private final ContainerSessionState boundSession;

        public WindowOpenVerification(
            ContainerHookDecision decision,
            boolean boundMotorWindow,
            boolean previousBindingLost,
            String reasonCode,
            String message,
            ContainerSessionState boundSession) {
            this.decision = decision;
            this.boundMotorWindow = boundMotorWindow;
            this.previousBindingLost = previousBindingLost;
            this.reasonCode = reasonCode;
            this.message = message;
            this.boundSession = boundSession;
        }

        public ContainerHookDecision decision() {
            return decision;
        }

        public boolean boundMotorWindow() {
            return boundMotorWindow;
        }

        public boolean previousBindingLost() {
            return previousBindingLost;
        }

        public String reasonCode() {
            return reasonCode;
        }

        public String message() {
            return message;
        }

        public Optional<ContainerSessionState> boundSession() {
            return Optional.ofNullable(boundSession);
        }
    }

    private long openSequenceCounter;
    private PendingOpenExpectation pendingOpen;
    private ContainerSessionState activeSession;
    private int lastObservedPlayerWindowId;

    public long nextOpenSequence() {
        return openSequenceCounter + 1;
    }

    public void armPendingOpen(PendingOpenExpectation expectation) {
        this.pendingOpen = Objects.requireNonNull(expectation, "expectation");
    }

    public Optional<PendingOpenExpectation> pendingOpen() {
        return Optional.ofNullable(pendingOpen);
    }

    public void clearPendingOpen() {
        this.pendingOpen = null;
    }

    public Optional<ContainerSessionState> activeSession() {
        if (activeSession == null || !activeSession.isOwnedByMotor()) {
            return Optional.empty();
        }
        return Optional.of(activeSession);
    }

    public int lastObservedPlayerWindowId() {
        return lastObservedPlayerWindowId;
    }

    /**
     * Evaluates an incoming {@link ContainerWindowEvent} forwarded from {@code platform-mixins}.
     */
    public WindowOpenVerification onWindowOpen(ContainerWindowEvent event) {
        Objects.requireNonNull(event, "event");
        long seq = ++openSequenceCounter;
        int windowId = event.windowId();

        boolean hadActive = activeSession != null && activeSession.isOwnedByMotor();
        boolean reusedWindowId = hadActive && activeSession.windowId() == windowId;

        if (pendingOpen == null) {
            // Unrequested window (e.g. player manually opened a container or server reused windowId)
            if (hadActive) {
                activeSession.relinquishOwnership();
                activeSession = null;
            }
            lastObservedPlayerWindowId = windowId;
            String code = reusedWindowId ? MotorReasonCodes.WINDOW_ID_REUSED : MotorReasonCodes.WINDOW_CHANGED;
            String msg = reusedWindowId
                ? "New window reused windowId=" + windowId + " without motor open request; relinquished binding to player"
                : "Player-opened window (windowId=" + windowId + ", seq=" + seq + "); passing through to player";
            return new WindowOpenVerification(
                ContainerHookDecision.PASS_THROUGH,
                false,
                hadActive,
                code,
                msg,
                null);
        }

        PendingOpenExpectation expected = pendingOpen;
        pendingOpen = null;

        // Factor 1: Valid server container windowId (0 is player personal inventory)
        if (windowId <= 0) {
            if (hadActive) {
                activeSession.relinquishOwnership();
                activeSession = null;
            }
            return new WindowOpenVerification(
                ContainerHookDecision.PASS_THROUGH,
                false,
                hadActive,
                MotorReasonCodes.WINDOW_CHANGED,
                "Invalid container windowId=" + windowId + "; passing through",
                null);
        }

        // Reserve a single opening round. A late or pre-request packet cannot bind this request.
        if (hadActive || seq != expected.expectedOpenSequence()
            || event.receivedAtMonotonicNanos() < expected.requestedAtMonotonicNanos()
            || event.receivedAtMonotonicNanos() > expected.deadlineMonotonicNanos()) {
            invalidateActiveSession();
            return new WindowOpenVerification(
                ContainerHookDecision.PASS_THROUGH,
                false,
                hadActive,
                MotorReasonCodes.WINDOW_ID_REUSED,
                "窗口轮次或回包时间不匹配，已交还玩家",
                null);
        }

        // Factor 3: Container type verification
        if (!matchesContainerType(expected.expectedContainerType(), event.containerTypeName())) {
            if (hadActive) {
                activeSession.relinquishOwnership();
                activeSession = null;
            }
            lastObservedPlayerWindowId = windowId;
            return new WindowOpenVerification(
                ContainerHookDecision.PASS_THROUGH,
                false,
                hadActive,
                MotorReasonCodes.WINDOW_TYPE_MISMATCH,
                "Container type mismatch: expected '" + expected.expectedContainerType()
                    + "', actual '" + event.containerTypeName() + "'; yielding to player",
                null);
        }

        // Factor 4: Target position/identity verification
        if (!matchesTargetPosition(expected.targetRef().position(), event.targetPosition())) {
            if (hadActive) {
                activeSession.relinquishOwnership();
                activeSession = null;
            }
            lastObservedPlayerWindowId = windowId;
            return new WindowOpenVerification(
                ContainerHookDecision.PASS_THROUGH,
                false,
                hadActive,
                MotorReasonCodes.WINDOW_TARGET_MISMATCH,
                "Container target mismatch: expected " + expected.targetRef().position()
                    + ", actual " + event.targetPosition().map(Object::toString).orElse("ABSENT")
                    + "; yielding to player",
                null);
        }

        // All 4 factors verified -> bind ContainerSessionId and suppress popup GUI
        ContainerSessionId boundId = new ContainerSessionId(
            expected.taskId(),
            expected.targetRef(),
            windowId,
            seq);
        activeSession = new ContainerSessionState(boundId, expected.generation, event.containerTypeName(),
            expected.targetRef(), event.receivedAtMonotonicNanos());
        lastObservedPlayerWindowId = 0;

        return new WindowOpenVerification(
            ContainerHookDecision.SUPPRESS_GUI_OPEN,
            true,
            hadActive,
            MotorReasonCodes.WINDOW_BOUND,
            "Bound silent container session " + boundId + " (" + event.containerTypeName() + ")",
            activeSession);
    }

    /**
     * Handles server or client window close notifications.
     */
    public boolean onWindowClosed(int windowId) {
        if (lastObservedPlayerWindowId == windowId) {
            lastObservedPlayerWindowId = 0;
        }
        if (activeSession != null && activeSession.windowId() == windowId) {
            activeSession.relinquishOwnership();
            activeSession = null;
            return true;
        }
        return false;
    }

    /**
     * Verifies all four identity factors of an action's {@link ContainerSessionId} against the
     * currently active motor-owned session and live client container.
     */
    public String verifyActiveBinding(
        ContainerSessionId requestedSession,
        TaskId requestedTask,
        TargetRef requestedTarget,
        int liveClientWindowId,
        String liveContainerType) {
        if (activeSession == null || !activeSession.isOwnedByMotor()) {
            return MotorReasonCodes.WINDOW_UNBOUND;
        }
        if (requestedSession == null) {
            return MotorReasonCodes.WINDOW_UNBOUND;
        }
        if (activeSession.windowId() != requestedSession.windowId()) {
            return MotorReasonCodes.WINDOW_CHANGED;
        }
        if (activeSession.openSequence() != requestedSession.openSequence()) {
            return MotorReasonCodes.WINDOW_ID_REUSED;
        }
        if (!activeSession.sessionId().equals(requestedSession)
            || !requestedSession.taskId().equals(requestedTask)
            || !activeSession.targetRef().equals(requestedTarget)) {
            return MotorReasonCodes.WINDOW_TARGET_MISMATCH;
        }
        if (liveClientWindowId != activeSession.windowId()) {
            activeSession.relinquishOwnership();
            activeSession = null;
            return MotorReasonCodes.WINDOW_CHANGED;
        }
        if (!matchesContainerType(activeSession.containerTypeName(), liveContainerType)) {
            activeSession.relinquishOwnership();
            activeSession = null;
            return MotorReasonCodes.WINDOW_TYPE_MISMATCH;
        }
        return "";
    }

    public void invalidateActiveSession() {
        if (activeSession != null) {
            activeSession.relinquishOwnership();
            activeSession = null;
        }
        pendingOpen = null;
    }

    public void resetForNewWorldSession() {
        invalidateActiveSession();
        lastObservedPlayerWindowId = 0;
    }

    public static boolean matchesContainerType(String expected, String actual) {
        if (expected == null || expected.trim().isEmpty()) {
            return false;
        }
        if (actual == null || actual.trim().isEmpty()) {
            return false;
        }
        String exp = expected.trim();
        String act = actual.trim();
        return exp.equals(act) || (isStandardChest(exp) && isStandardChest(act));
    }

    private static boolean isStandardChest(String name) {
        return "ContainerChest".equals(name) || "net.minecraft.inventory.ContainerChest".equals(name);
    }

    private static boolean matchesTargetPosition(BlockPos3 expected, Optional<BlockPos3> actual) {
        if (!actual.isPresent()) {
            return false;
        }
        return expected.equals(actual.get());
    }
}
