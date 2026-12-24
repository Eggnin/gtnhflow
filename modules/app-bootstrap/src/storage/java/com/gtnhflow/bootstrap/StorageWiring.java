package com.gtnhflow.bootstrap;

import net.minecraftforge.client.ClientCommandHandler;

import com.gtnhflow.feature.storage.StoragePlugin;
import com.gtnhflow.platform.perception.WorldProbeAccess;
import com.gtnhflow.platform.ui.adapter.LocalStorageCommand;

/** Optional assembly. Only the trusted command host receives session grant and player control callbacks. */
final class StorageWiring {

    static final boolean ENABLED = true;

    private StorageWiring() {}

    static StoragePlugin register(ClientPlatform platform) {
        StoragePlugin plugin = new StoragePlugin();
        platform.runtime.pluginLifecycleHost()
            .registerPlugin(plugin);
        platform.runtime.actionSupportPolicy()
            .registerPluginWhitelist(plugin.pluginId(), plugin::rejectionReason);
        return plugin;
    }

    static void install(ClientPlatform platform, WorldProbeAccess world, ClientPlatform.Clock clock) {
        ClientCommandHandler.instance.registerCommand(command(platform, world, clock, register(platform)));
    }

    static LocalStorageCommand command(ClientPlatform platform, WorldProbeAccess world, ClientPlatform.Clock clock,
        StoragePlugin plugin) {
        LocalStorageCommand local = new LocalStorageCommand(
            platform.runtime.readOnlyPerception(),
            world::crosshairBlockPosition,
            platform.perception::mayGrantLocalWithdrawal,
            platform.runtime.storageViews()::allowWithdrawal,
            ref -> platform.runtime.storageViews()
                .change(ref, false),
            plugin::submit,
            plugin::fill,
            plugin::unit,
            plugin::latest,
            plugin::delivered,
            platform.runtime.taskKernel()::resumeTask,
            id -> platform.runtime.taskKernel()
                .cancelTask(id, "PLAYER_CANCELLED"),
            platform.capture::record,
            clock::clientTick);
        platform.ui.attachTools(plugin.installTerminal(local::visitChoices), local.tools());
        return local;
    }
}
