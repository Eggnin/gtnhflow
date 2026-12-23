package com.gtnhflow.api.internal.motor;

import java.util.Optional;

import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;

/**
 * Restricted physical execution port implemented by {@code platform-motor} and invoked exclusively
 * by {@code platform-runtime} after G07 permit or lease issuance.
 */
public interface MotorService {

    MotorPrecheckResult evaluateFeasibility(ActionRequest request);

    MotorExecutionReport executeAtomic(ActionPermit permit);

    void startOrContinueLease(ControlLease lease);

    void releaseAllSimulatedInputs(String reason);

    Optional<ContainerSessionId> activeContainerSession();
}
