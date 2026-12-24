package com.gtnhflow.bootstrap;

import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

import net.minecraftforge.client.ClientCommandHandler;

import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.feature.crafting.CraftingPlugin;
import com.gtnhflow.feature.crafting.core.planner.Material;
import com.gtnhflow.platform.perception.WorldProbeAccess;
import com.gtnhflow.platform.ui.adapter.LocalWindowCommand;

/** Registration only. The host handles the local player's explicit per-instance grants. */
final class CraftingWiring {

    static final boolean ENABLED = true;

    private CraftingWiring() {}

    static void install(ClientPlatform platform, WorldProbeAccess world, Supplier<List<SlotSnapshot>> inventory,
        ClientPlatform.Clock clock) {
        CraftingPlugin plugin = CraftingPlugin.forClient(
            () -> platform.runtime.sessionManager()
                .currentWorldKey()
                .orElse(null));
        ClientCommandHandler.instance.registerCommand(command(platform, world, inventory, clock, plugin));
    }

    static LocalWindowCommand command(ClientPlatform platform, WorldProbeAccess world,
        Supplier<List<SlotSnapshot>> inventory, ClientPlatform.Clock clock, CraftingPlugin plugin) {
        platform.runtime.pluginLifecycleHost()
            .registerPlugin(plugin);
        platform.runtime.actionSupportPolicy()
            .registerPluginWhitelist(plugin.pluginId(), plugin::rejectionReason);
        platform.perception.bindWindowAccess(platform.runtime.storageViews()::windowAllowed);
        LocalWindowCommand local = new LocalWindowCommand(
            "flowcraft",
            platform.runtime.readOnlyPerception(),
            world::crosshairBlockPosition,
            inventory,
            platform.perception::mayGrantLocalWindow,
            platform.runtime.storageViews()::allowWindow,
            ref -> platform.runtime.storageViews()
                .change(ref, false),
            ref -> plugin.bindMachine(ref, Collections.emptyMap(), clock.monotonicNanos()),
            (ref, slots) -> plugin.previewAt(ref, slots, clock.monotonicNanos()),
            ref -> plugin.startAt(ref, clock.monotonicNanos()),
            () -> plugin.latestOrder()
                .map(progress -> progress.task),
            plugin::orderStatus,
            platform.runtime.taskKernel()::resumeTask,
            id -> platform.runtime.taskKernel()
                .cancelTask(id, "PLAYER_CANCELLED"),
            platform.capture::record,
            clock::clientTick,
            ref -> platform.perception.mayGrantLocalWithdrawal(ref) && plugin.supportsSource(ref)
                && platform.runtime.storageViews()
                    .allowWithdrawal(ref),
            (ref, item, amount, slots) -> plugin
                .previewSupplied(ref, Material.item(item), amount, slots, clock.monotonicNanos()),
            plugin::reservedBeforePickup);
        platform.ui
            .attachTools(plugin.installTerminal(local::pointed, inventory, clock::monotonicNanos), local.tools());
        return local;
    }
}
