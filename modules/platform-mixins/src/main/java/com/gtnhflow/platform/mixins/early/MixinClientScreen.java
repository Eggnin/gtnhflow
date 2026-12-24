package com.gtnhflow.platform.mixins.early;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Container;

import org.spongepowered.asm.lib.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnhflow.platform.mixins.ContainerWindowBridge;
import com.gtnhflow.platform.mixins.MixinHookGateway;

/** Observe only a committed change, after Forge has had the chance to replace or cancel the GUI. */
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
        require = 0)
    private void gtnhflow$onDisplayGuiScreen(GuiScreen next, CallbackInfo ci) {
        if (!MixinHookGateway.hasContainerHook() || this.thePlayer == null || next == this.currentScreen) {
            return;
        }
        Container previous = this.currentScreen instanceof GuiContainer
            ? ((GuiContainer) this.currentScreen).inventorySlots : null;
        Container incoming = next instanceof GuiContainer ? ((GuiContainer) next).inventorySlots : null;
        ContainerWindowBridge.onScreenChange(
            previous, incoming, this.thePlayer.openContainer, this.thePlayer.inventoryContainer, System.nanoTime());
    }
}
