package com.gtnhflow.feature.crafting.adapter;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.TargetRef;

/** Wire names for the verified whole-stack path. Does not register or authorize actions. */
public final class ChestProtocol {

    private ChestProtocol() {}

    public static Map<String, String> opening() {
        return Collections.singletonMap("expectedContainerType", "net.minecraft.inventory.ContainerChest");
    }

    public static boolean supports(TargetRef target) {
        String namespace = target.resourceKey().namespace();
        return !target.endpointId().isPresent()
            && ("container.chest".equals(namespace) || "container.double_chest".equals(namespace));
    }

    public static Optional<String> rejection(ActionRequest request) {
        if (!supports(request.targetRef())) return Optional.of("UNSUPPORTED_CONTAINER");
        Map<String, String> params = request.parameters();
        switch (request.actionKind()) {
            case OPEN_CONTAINER:
                if (opening().equals(params) && request.requiredCapability() == AccessCapability.OPEN
                    && !request.containerSessionId().isPresent()) return Optional.empty();
                break;
            case CONTAINER_CLICK:
                if (request.requiredCapability() == AccessCapability.EXTRACT
                    && request.containerSessionId().isPresent() && "SHIFT_TRANSFER".equals(params.get("operationDirection"))
                    && "1".equals(params.get("clickMode")) && params.containsKey("sourceSlot")
                    && params.containsKey("expectedItemRegistry") && params.containsKey("expectedDeltaUnits")) {
                    return Optional.empty();
                }
                break;
            case CLOSE_CONTAINER:
                if (request.requiredCapability() == AccessCapability.OPEN && params.isEmpty()
                    && request.containerSessionId().isPresent()) return Optional.empty();
                break;
            default:
                break;
        }
        return Optional.of("UNSUPPORTED_ACTION");
    }
}
