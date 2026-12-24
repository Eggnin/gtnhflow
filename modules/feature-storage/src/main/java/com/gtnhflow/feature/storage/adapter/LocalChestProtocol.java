package com.gtnhflow.feature.storage.adapter;

import java.util.Collections;
import java.util.Map;

import com.gtnhflow.api.publicapi.id.TargetRef;

/** Wire identity only. G06 independently verifies the loaded mod, inventory and actual window. */
public final class LocalChestProtocol {

    private LocalChestProtocol() {}

    public static boolean supports(TargetRef target) {
        return !target.endpointId().isPresent() && "container.local_chest".equals(target.resourceKey().namespace());
    }

    public static Map<String, String> opening() {
        return Collections.singletonMap("expectedContainerType", "cpw.mods.ironchest.ContainerIronChest");
    }
}
