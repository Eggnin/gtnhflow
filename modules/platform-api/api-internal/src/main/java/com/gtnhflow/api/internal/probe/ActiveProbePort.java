package com.gtnhflow.api.internal.probe;

import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;

/**
 * Restricted active telemetry probe port implemented by {@code platform-perception} and invoked
 * exclusively by {@code platform-runtime} after G07 permit issuance.
 */
public interface ActiveProbePort {

    /**
     * Registers the main-thread listener woken up once an in-flight probe receives a verified
     * response, fails, times out, or is invalidated (A03/A05).
     */
    void setCompletionListener(ProbeCompletionListener listener);

    ProbeQuotaDecision evaluateProbeQuota(TargetRef targetRef, long nowMonotonicNanos);

    ProbeDispatchResult dispatchProbe(ActionPermit permit);

    /**
     * Drives single-flight probe timeout and session-discard-window bookkeeping on the client main thread.
     */
    void onClientTick(long nowMonotonicNanos);

    void invalidateForSessionChange(SessionId newSessionId, DimensionId newDimensionId);
}
