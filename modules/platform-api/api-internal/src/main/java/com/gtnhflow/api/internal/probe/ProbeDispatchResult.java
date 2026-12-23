package com.gtnhflow.api.internal.probe;

import java.util.Objects;

import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.id.ActionId;

/**
 * Result of dispatching a single-flight active telemetry probe through {@link ActiveProbePort}.
 */
public final class ProbeDispatchResult {

    private final ActionId actionId;
    private final ActionOutcomeState state;
    private final String reasonCode;
    private final String message;
    private final long dispatchedAtMonotonicNanos;

    public ProbeDispatchResult(
        ActionId actionId,
        ActionOutcomeState state,
        String reasonCode,
        String message,
        long dispatchedAtMonotonicNanos) {
        this.actionId = Objects.requireNonNull(actionId, "actionId");
        this.state = Objects.requireNonNull(state, "state");
        this.reasonCode = reasonCode == null ? "" : reasonCode;
        this.message = message == null ? "" : message;
        this.dispatchedAtMonotonicNanos = dispatchedAtMonotonicNanos;
    }

    public ActionId actionId() {
        return actionId;
    }

    public ActionOutcomeState state() {
        return state;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String message() {
        return message;
    }

    public long dispatchedAtMonotonicNanos() {
        return dispatchedAtMonotonicNanos;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ProbeDispatchResult)) {
            return false;
        }
        ProbeDispatchResult other = (ProbeDispatchResult) o;
        return dispatchedAtMonotonicNanos == other.dispatchedAtMonotonicNanos
            && actionId.equals(other.actionId)
            && state == other.state
            && reasonCode.equals(other.reasonCode)
            && message.equals(other.message);
    }

    @Override
    public int hashCode() {
        return Objects.hash(actionId, state, reasonCode, message, dispatchedAtMonotonicNanos);
    }

    @Override
    public String toString() {
        return "ProbeDispatchResult{actionId=" + actionId + ", state=" + state + "}";
    }
}
