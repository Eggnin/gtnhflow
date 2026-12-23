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

    ProbeQuotaDecision evaluateProbeQuota(TargetRef targetRef, long nowMonotonicNanos);

    ProbeDispatchResult dispatchProbe(ActionPermit permit);

    void invalidateForSessionChange(SessionId newSessionId, DimensionId newDimensionId);
}
