package com.gtnhflow.bootstrap;

import com.gtnhflow.feature.crafting.CraftingPlugin;

/** No command, access grant or physical transport is enabled by registration. */
final class CraftingWiring {

    private CraftingWiring() {}

    static void install(ClientPlatform platform) {
        CraftingPlugin plugin = CraftingPlugin.forClient(
            () -> platform.runtime.sessionManager()
                .currentWorldKey()
                .orElse(null));
        platform.runtime.pluginLifecycleHost()
            .registerPlugin(plugin);
        platform.runtime.actionSupportPolicy()
            .registerPluginWhitelist(plugin.pluginId(), plugin::rejectionReason);
    }
}
