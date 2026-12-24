package com.gtnhflow.bootstrap;

import java.util.List;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.perception.WorldProbeAccess;

final class CraftingWiring {

    static final boolean ENABLED = false;

    private CraftingWiring() {}

    static void install(ClientPlatform platform, WorldProbeAccess world, Supplier<List<SlotSnapshot>> inventory,
        ClientPlatform.Clock clock) {
        // Disabled at build time. No plugin or whitelist is registered.
    }
}
