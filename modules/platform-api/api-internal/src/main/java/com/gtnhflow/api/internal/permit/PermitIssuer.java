package com.gtnhflow.api.internal.permit;

import java.util.Map;

import com.gtnhflow.api.publicapi.action.ActionRequest;

/**
 * Restricted permit & lease authority implemented exclusively by {@code platform-runtime} (G07).
 */
public interface PermitIssuer {

    ActionPermit issueAtomicPermit(ActionRequest request, long nowMonotonicNanos);

    ControlLease issueControlLease(
        ActionRequest request,
        int maxDurationTicks,
        Map<String, String> stopConditions,
        long nowMonotonicNanos);

    boolean consumePermit(ActionPermit permit, long nowMonotonicNanos);

    LeaseRenewalStatus renewLease(ControlLease lease, long nowMonotonicNanos);

    void revokeLease(String leaseId, String reason);
}
