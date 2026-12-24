package com.gtnhflow.platform.mixins.late.storage;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnhflow.platform.mixins.ContainerWindowBridge;

import appeng.core.sync.packets.PacketInventoryAction;
import appeng.helpers.InventoryAction;

@Mixin(value = PacketInventoryAction.class, remap = false)
public abstract class MixinInventoryAction {

    @Shadow
    @Final
    private InventoryAction action;

    @Inject(method = "clientPacketData", at = @At("RETURN"), require = 0, remap = false)
    private void gtnhflow$handApplied(CallbackInfo ci) {
        if (action == InventoryAction.UPDATE_HAND) ContainerWindowBridge.afterNativeHand(System.nanoTime());
    }
}
