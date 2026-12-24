package com.gtnhflow.api.internal.probe;

import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;

/**
 * Asynchronous completion/timeout notification delivered from {@code platform-perception} to
 * {@code platform-runtime} so a waiting step can wake up once and re-enter G01 with a new
 * {@code ActionId} (specs/platform-core.md §3, A03/A05).
 */
public final class ProbeCompletionEvent {

    private final ActionId probeActionId;
    private final SessionId sessionId;
    private final TargetRef targetRef;
    private final ProbeCompletionState state;
    private final String reasonCode;
    private final String message;
    private final TargetTelemetrySnapshot telemetrySnapshot;
    private final long completedAtMonotonicNanos;

    public ProbeCompletionEvent(
        ActionId probeActionId,
        SessionId sessionId,
        TargetRef targetRef,
        ProbeCompletionState state,
        String reasonCode,
        String message,
        TargetTelemetrySnapshot telemetrySnapshot,
        long completedAtMonotonicNanos) {
        this.probeActionId = Objects.requireNonNull(probeActionId, "probeActionId");
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.targetRef = Objects.requireNonNull(targetRef, "targetRef");
        this.state = Objects.requireNonNull(state, "state");
        this.reasonCode = reasonCode == null ? "" : reasonCode;
        this.message = message == null ? "" : message;
        if (state == ProbeCompletionState.COMPLETED_FRESH && telemetrySnapshot == null) {
            throw new IllegalArgumentException("COMPLETED_FRESH probe event requires a TargetTelemetrySnapshot");
        }
        this.telemetrySnapshot = telemetrySnapshot;
        this.completedAtMonotonicNanos = completedAtMonotonicNanos;
    }

    public ActionId probeActionId() {
        return probeActionId;
    }

    public SessionId sessionId() {
        return sessionId;
    }

    public TargetRef targetRef() {
        return targetRef;
    }

    public ProbeCompletionState state() {
        return state;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String message() {
        return message;
    }

    public Optional<TargetTelemetrySnapshot> telemetrySnapshot() {
        return Optional.ofNullable(telemetrySnapshot);
    }

    public long completedAtMonotonicNanos() {
        return completedAtMonotonicNanos;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ProbeCompletionEvent)) {
            return false;
        }
        ProbeCompletionEvent other = (ProbeCompletionEvent) o;
        return completedAtMonotonicNanos == other.completedAtMonotonicNanos
            && probeActionId.equals(other.probeActionId)
            && sessionId.equals(other.sessionId)
            && targetRef.equals(other.targetRef)
            && state == other.state
            && reasonCode.equals(other.reasonCode)
            && message.equals(other.message)
            && Objects.equals(telemetrySnapshot, other.telemetrySnapshot);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            probeActionId,
            sessionId,
            targetRef,
            state,
            reasonCode,
            message,
            telemetrySnapshot,
            completedAtMonotonicNanos);
    }

    @Override
    public String toString() {
        return "ProbeCompletionEvent{probeActionId=" + probeActionId
            + ", state=" + state
            + ", reasonCode='" + reasonCode + "'"
            + "}";
    }
}
