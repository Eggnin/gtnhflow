package com.gtnhflow.platform.motor.container;

import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.StoragePort;

/** Main-thread observation sources supplied by the assembly, never available to plugins. */
public interface BlockTransferTransport {

    void bind(Function<BlockPos3, Optional<ContainerInventorySnapshot>> sample,
        Function<TargetRef, Optional<StoragePort>> resolve, Function<FluidKey, Optional<CarrierFill>> carrier);

    boolean supports(String adapter);

    default Optional<com.gtnhflow.platform.motor.MotorPlayerController.Vec3d> aim(TargetRef target,
        Map<String, String> parameters) {
        return Optional.empty();
    }

    String refusal(TargetRef target, Map<String, String> parameters);

    boolean stillCurrent(TargetRef target);

    void reset();
}
