package com.gtnhflow.api.internal.permit;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ExecutionMode;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;

/**
 * Short-period continuous control lease (e.g. navigation movement, smooth turning, sustained
 * physical input) with explicit deadline and stop conditions (specs/platform-core.md §2.1).
 */
public final class ControlLease {

    private final String leaseId;
    private final SessionId sessionId;
    private final TaskId taskId;
    private final TaskGeneration generation;
    private final ActionKind actionKind;
    private final TargetRef targetRef;
    private final int maxDurationTicks;
    private final long issuedAtMonotonicNanos;
    private final long expiresAtMonotonicNanos;
    private final Map<String, String> stopConditions;

    public ControlLease(
        String leaseId,
        SessionId sessionId,
        TaskId taskId,
        TaskGeneration generation,
        ActionKind actionKind,
        TargetRef targetRef,
        int maxDurationTicks,
        long issuedAtMonotonicNanos,
        long expiresAtMonotonicNanos,
        Map<String, String> stopConditions) {
        this.leaseId = requireNonBlank(leaseId, "leaseId");
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.taskId = Objects.requireNonNull(taskId, "taskId");
        this.generation = Objects.requireNonNull(generation, "generation");
        this.actionKind = Objects.requireNonNull(actionKind, "actionKind");
        if (actionKind.requiredExecutionMode() != ExecutionMode.CONTINUOUS_LEASE) {
            throw new IllegalArgumentException(
                "ControlLease requires a CONTINUOUS_LEASE ActionKind, got " + actionKind);
        }
        this.targetRef = Objects.requireNonNull(targetRef, "targetRef");
        if (!sessionId.equals(targetRef.sessionId())) {
            throw new IllegalArgumentException("Lease target belongs to a different session");
        }
        if (maxDurationTicks < 1) {
            throw new IllegalArgumentException("maxDurationTicks must be >= 1, got " + maxDurationTicks);
        }
        if (expiresAtMonotonicNanos < issuedAtMonotonicNanos) {
            throw new IllegalArgumentException("Lease expiry cannot precede issuance");
        }
        this.maxDurationTicks = maxDurationTicks;
        this.issuedAtMonotonicNanos = issuedAtMonotonicNanos;
        this.expiresAtMonotonicNanos = expiresAtMonotonicNanos;
        this.stopConditions = copyMap(stopConditions);
    }

    public String leaseId() {
        return leaseId;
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

    public int maxDurationTicks() {
        return maxDurationTicks;
    }

    public long issuedAtMonotonicNanos() {
        return issuedAtMonotonicNanos;
    }

    public long expiresAtMonotonicNanos() {
        return expiresAtMonotonicNanos;
    }

    public Map<String, String> stopConditions() {
        return stopConditions;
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
                Objects.requireNonNull(entry.getKey(), "stopConditions key"),
                Objects.requireNonNull(entry.getValue(), "stopConditions value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ControlLease)) {
            return false;
        }
        ControlLease other = (ControlLease) o;
        return maxDurationTicks == other.maxDurationTicks
            && issuedAtMonotonicNanos == other.issuedAtMonotonicNanos
            && expiresAtMonotonicNanos == other.expiresAtMonotonicNanos
            && leaseId.equals(other.leaseId)
            && sessionId.equals(other.sessionId)
            && taskId.equals(other.taskId)
            && generation.equals(other.generation)
            && actionKind == other.actionKind
            && targetRef.equals(other.targetRef)
            && stopConditions.equals(other.stopConditions);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            leaseId,
            sessionId,
            taskId,
            generation,
            actionKind,
            targetRef,
            maxDurationTicks,
            issuedAtMonotonicNanos,
            expiresAtMonotonicNanos,
            stopConditions);
    }

    @Override
    public String toString() {
        return "ControlLease{leaseId=" + leaseId
            + ", kind=" + actionKind
            + ", maxTicks=" + maxDurationTicks
            + "}";
    }
}
