package com.gtnhflow.api.internal.permit;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.ExecutionMode;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;

/**
 * Single-use atomic execution permit issued exclusively on the main thread by G07.
 *
 * <p>Restricted contract: invisible to feature plugins, UI, and diagnostics. Permits MUST be
 * consumed once and MUST NEVER be cached or replayed (ARCHITECTURE_RULES.md §5.2).
 */
public final class ActionPermit {

    private final String permitToken;
    private final ActionId actionId;
    private final SessionId sessionId;
    private final TaskId taskId;
    private final TaskGeneration generation;
    private final ActionKind actionKind;
    private final TargetRef targetRef;
    private final ContainerSessionId containerSessionId;
    private final Map<String, String> boundParameters;
    private final AtomicResourceScope resourceScope;
    private final long issuedAtMonotonicNanos;
    private final long expiresAtMonotonicNanos;

    /** Compatibility constructor. An absent resource scope supplies no evidence of an empty effect set. */
    public ActionPermit(
        String permitToken,
        ActionId actionId,
        SessionId sessionId,
        TaskId taskId,
        TaskGeneration generation,
        ActionKind actionKind,
        TargetRef targetRef,
        ContainerSessionId containerSessionId,
        Map<String, String> boundParameters,
        long issuedAtMonotonicNanos,
        long expiresAtMonotonicNanos) {
        this(permitToken, actionId, sessionId, taskId, generation, actionKind, targetRef, containerSessionId,
            boundParameters, issuedAtMonotonicNanos, expiresAtMonotonicNanos, null);
    }

    /** Bind G07 to the exact request, the verified G03 locks and the protocol's possible effects. */
    public ActionPermit(
        String permitToken,
        ActionRequest request,
        AtomicResourceScope resourceScope,
        long issuedAtMonotonicNanos,
        long expiresAtMonotonicNanos) {
        this(permitToken, request.actionId(), request.targetRef().sessionId(), request.taskId(), request.generation(),
            request.actionKind(), request.targetRef(), request.containerSessionId().orElse(null), request.parameters(),
            issuedAtMonotonicNanos, expiresAtMonotonicNanos, Objects.requireNonNull(resourceScope, "resourceScope"));
        if (!resourceScope.lockBindings().keySet().containsAll(request.requiredResources())) {
            throw new IllegalArgumentException("The lock group must cover every requested resource");
        }
        boolean readOnly = actionKind == ActionKind.ACTIVE_PROBE;
        if (readOnly != resourceScope.possibleEffects().isEmpty()) {
            throw new IllegalArgumentException("Only read-only probes have an empty effect set");
        }
        if (request.deadlineMonotonicNanos() > 0L && expiresAtMonotonicNanos > request.deadlineMonotonicNanos()) {
            throw new IllegalArgumentException("Permit exceeds the request deadline");
        }
    }

    private ActionPermit(
        String permitToken,
        ActionId actionId,
        SessionId sessionId,
        TaskId taskId,
        TaskGeneration generation,
        ActionKind actionKind,
        TargetRef targetRef,
        ContainerSessionId containerSessionId,
        Map<String, String> boundParameters,
        long issuedAtMonotonicNanos,
        long expiresAtMonotonicNanos,
        AtomicResourceScope resourceScope) {
        this.permitToken = requireNonBlank(permitToken, "permitToken");
        this.actionId = Objects.requireNonNull(actionId, "actionId");
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.taskId = Objects.requireNonNull(taskId, "taskId");
        this.generation = Objects.requireNonNull(generation, "generation");
        this.actionKind = Objects.requireNonNull(actionKind, "actionKind");
        if (actionKind.requiredExecutionMode() != ExecutionMode.ATOMIC_PERMIT) {
            throw new IllegalArgumentException(
                "ActionPermit requires an ATOMIC_PERMIT ActionKind, got " + actionKind);
        }
        this.targetRef = Objects.requireNonNull(targetRef, "targetRef");
        if (!sessionId.equals(targetRef.sessionId())) {
            throw new IllegalArgumentException("Permit target belongs to a different session");
        }
        if (containerSessionId != null && (!taskId.equals(containerSessionId.taskId())
            || !targetRef.equals(containerSessionId.targetRef()) || containerSessionId.windowId() <= 0)) {
            throw new IllegalArgumentException("Permit window must match the task and target");
        }
        this.resourceScope = resourceScope;
        this.containerSessionId = containerSessionId;
        this.boundParameters = copyMap(boundParameters);
        if (expiresAtMonotonicNanos < issuedAtMonotonicNanos) {
            throw new IllegalArgumentException("Permit expiry cannot precede issuance");
        }
        this.issuedAtMonotonicNanos = issuedAtMonotonicNanos;
        this.expiresAtMonotonicNanos = expiresAtMonotonicNanos;
    }

    public String permitToken() {
        return permitToken;
    }

    public ActionId actionId() {
        return actionId;
    }

    public SessionId sessionId() {
        return sessionId;
    }

    public TaskId taskId() {
        return taskId;
    }

    public TaskGeneration generation() {
        return generation;
    }

    public ActionKind actionKind() {
        return actionKind;
    }

    public TargetRef targetRef() {
        return targetRef;
    }

    public Optional<ContainerSessionId> containerSessionId() {
        return Optional.ofNullable(containerSessionId);
    }

    public Map<String, String> boundParameters() {
        return boundParameters;
    }

    /** Immutable facts may be kept for reconciliation after the permit itself has been consumed. */
    public Optional<AtomicResourceScope> resourceScope() {
        return Optional.ofNullable(resourceScope);
    }

    public long issuedAtMonotonicNanos() {
        return issuedAtMonotonicNanos;
    }

    public long expiresAtMonotonicNanos() {
        return expiresAtMonotonicNanos;
    }

    public boolean isExpiredAt(long nowMonotonicNanos) {
        return nowMonotonicNanos > expiresAtMonotonicNanos;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    private static Map<String, String> copyMap(Map<String, String> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> copy = new LinkedHashMap<String, String>(input.size());
        for (Map.Entry<String, String> entry : input.entrySet()) {
            copy.put(
                Objects.requireNonNull(entry.getKey(), "boundParameters key"),
                Objects.requireNonNull(entry.getValue(), "boundParameters value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ActionPermit)) {
            return false;
        }
        ActionPermit other = (ActionPermit) o;
        return issuedAtMonotonicNanos == other.issuedAtMonotonicNanos
            && expiresAtMonotonicNanos == other.expiresAtMonotonicNanos
            && permitToken.equals(other.permitToken)
            && actionId.equals(other.actionId)
            && sessionId.equals(other.sessionId)
            && taskId.equals(other.taskId)
            && generation.equals(other.generation)
            && actionKind == other.actionKind
            && targetRef.equals(other.targetRef)
            && Objects.equals(containerSessionId, other.containerSessionId)
            && Objects.equals(resourceScope, other.resourceScope)
            && boundParameters.equals(other.boundParameters);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            permitToken,
            actionId,
            sessionId,
            taskId,
            generation,
            actionKind,
            targetRef,
            containerSessionId,
            resourceScope,
            boundParameters,
            issuedAtMonotonicNanos,
            expiresAtMonotonicNanos);
    }

    @Override
    public String toString() {
        return "ActionPermit{token=" + permitToken + ", actionId=" + actionId + ", kind=" + actionKind + "}";
    }
}
