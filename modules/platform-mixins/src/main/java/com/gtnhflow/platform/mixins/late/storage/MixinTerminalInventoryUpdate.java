package com.gtnhflow.platform.mixins.late.storage;

import net.minecraft.client.gui.GuiScreen;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.gtnhflow.platform.mixins.ContainerWindowBridge;

import appeng.core.sync.packets.PacketMEInventoryUpdate;

/** GTNHRTS MixinPacketMEInventoryUpdate: change only the local packet recipient. */
@Mixin(value = PacketMEInventoryUpdate.class, remap = false)
public abstract class MixinTerminalInventoryUpdate {
    @ModifyVariable(method = "clientPacketData", at = @At("STORE"), ordinal = 0, require = 0, remap = false)
    private GuiScreen gtnhflow$inventoryReceiver(GuiScreen visible) {
        return ContainerWindowBridge.inventoryReceiver(visible);
    }
}
