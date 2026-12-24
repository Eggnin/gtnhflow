package com.gtnhflow.platform.mixins.early;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.GuiScreen;

import org.spongepowered.asm.lib.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnhflow.platform.mixins.ContainerWindowBridge;
import com.gtnhflow.platform.mixins.MixinHookGateway;

/** Forge cancellation and replacement run first. Only the host may accept a background screen. */
@Mixin(Minecraft.class)
public abstract class MixinClientScreen {

    @Shadow
    public GuiScreen currentScreen;

    @Shadow
    public EntityClientPlayerMP thePlayer;

    @Inject(
        method = "displayGuiScreen(Lnet/minecraft/client/gui/GuiScreen;)V",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/client/Minecraft;currentScreen:Lnet/minecraft/client/gui/GuiScreen;",
            opcode = Opcodes.PUTFIELD,
            ordinal = 0),
        cancellable = true,
        require = 0)
    private void gtnhflow$onDisplayGuiScreen(GuiScreen next, CallbackInfo ci) {
        if (!MixinHookGateway.hasContainerHook() || this.thePlayer == null || next == this.currentScreen) {
            return;
        }
        if (ContainerWindowBridge.beforeScreenChange(this.currentScreen, next, this.thePlayer.openContainer,
            this.thePlayer.inventoryContainer, System.nanoTime())) ci.cancel();
    }
}
