package com.gtnhflow.feature.crafting.adapter;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Static protocol identifiers only. Availability and server acknowledgements are owned by the platform. */
public final class SingleMachineProtocol {
    private SingleMachineProtocol() {}

    public static Map<String, String> open() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("windowMode", "MAPPED_SLOTS");
        params.put("expectedContainerType", "com.cleanroommc.modularui.screen.ModularContainer");
        return Collections.unmodifiableMap(params);
    }
}
