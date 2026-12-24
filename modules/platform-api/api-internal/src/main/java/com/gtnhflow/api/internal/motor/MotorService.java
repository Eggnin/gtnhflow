package com.gtnhflow.api.internal.motor;

import java.util.Optional;

import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.perception.VerifiedWindow;

/**
 * Restricted physical execution port implemented by {@code platform-motor} and invoked exclusively
 * by {@code platform-runtime} after G07 permit or lease issuance.
 */
public interface MotorService {

    /**
     * Registers the main-thread listener receiving asynchronous cross-tick atomic receipts and
     * continuous lease transitions (M01/M02/M05/M06).
     */
    void setReportListener(MotorReportListener listener);

    MotorPrecheckResult evaluateFeasibility(ActionRequest request);

    /**
     * Dispatches a single atomic action under {@code permit}, returning its immediate state
     * ({@code PENDING} for cross-tick protocol confirmation, or terminal state when resolved
     * immediately). Subsequent asynchronous settlement is delivered via {@link MotorReportListener}.
     */
    MotorExecutionReport executeAtomic(ActionPermit permit);

    /**
     * Starts or renews a short-period continuous control lease, returning the immediate status.
     * Subsequent progress, blockage, expiry, or player takeover is delivered via
     * {@link MotorReportListener}.
     */
    ControlLeaseReport startOrContinueLease(ControlLease lease);

    /**
     * Advances active leases and checks pending atomic receipt timeouts on the client main thread.
     */
    void onClientTick(long nowMonotonicNanos);

    void releaseAllSimulatedInputs(String reason);

    Optional<ContainerSessionId> activeContainerSession();

    /** Never publish predicted contents, unmapped windows or in-flight transitions. */
    default Optional<VerifiedWindow> verifiedWindow(ContainerSessionId window) {
        return Optional.empty();
    }
}
