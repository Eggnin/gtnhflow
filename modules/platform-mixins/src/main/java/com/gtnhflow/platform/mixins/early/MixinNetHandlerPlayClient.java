package com.gtnhflow.platform.mixins.early;

import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S23PacketBlockChange;
import net.minecraft.network.play.server.S24PacketBlockAction;
import net.minecraft.network.play.server.S2DPacketOpenWindow;
import net.minecraft.network.play.server.S2FPacketSetSlot;
import net.minecraft.network.play.server.S30PacketWindowItems;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnhflow.platform.mixins.ContainerWindowBridge;
import com.gtnhflow.platform.mixins.MixinHookGateway;

/**
 * Passive packet observations. Read counts before vanilla hands stack references to containers,
 * and observe the open packet after vanilla has had the opportunity to assign the window ID.
 */
@Mixin(NetHandlerPlayClient.class)
public abstract class MixinNetHandlerPlayClient {

    @Inject(method = "addToSendQueue(Lnet/minecraft/network/Packet;)V", at = @At("HEAD"), require = 0)
    private void gtnhflow$onOutgoingPacket(Packet packet, CallbackInfo ci) {
        ContainerWindowBridge.onOutgoingPacket(packet, System.nanoTime());
    }

    @Inject(
        method = "handleOpenWindow(Lnet/minecraft/network/play/server/S2DPacketOpenWindow;)V",
        at = @At("RETURN"),
        require = 0)
    private void gtnhflow$onOpenWindow(S2DPacketOpenWindow packet, CallbackInfo ci) {
        ContainerWindowBridge.onOpenWindow(packet, System.nanoTime());
    }

    @Inject(method = "handleBlockChange(Lnet/minecraft/network/play/server/S23PacketBlockChange;)V",
        at = @At("RETURN"), require = 0)
    private void gtnhflow$afterBlockChange(S23PacketBlockChange packet, CallbackInfo ci) {
        ContainerWindowBridge.afterBlockChange(packet, System.nanoTime());
    }

    @Inject(method = "handleBlockAction(Lnet/minecraft/network/play/server/S24PacketBlockAction;)V",
        at = @At("RETURN"), require = 0)
    private void gtnhflow$afterBlockAction(S24PacketBlockAction packet, CallbackInfo ci) {
        ContainerWindowBridge.afterBlockAction(packet, System.nanoTime());
    }

    @Inject(
        method = "handleWindowItems(Lnet/minecraft/network/play/server/S30PacketWindowItems;)V",
        at = @At("HEAD"),
        require = 0)
    private void gtnhflow$onWindowItems(S30PacketWindowItems packet, CallbackInfo ci) {
        ContainerWindowBridge.onWindowItems(packet, System.nanoTime());
    }

    @Inject(
        method = "handleWindowItems(Lnet/minecraft/network/play/server/S30PacketWindowItems;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/inventory/Container;putStacksInSlots([Lnet/minecraft/item/ItemStack;)V",
            shift = At.Shift.AFTER),
        require = 0)
    private void gtnhflow$afterWindowItems(S30PacketWindowItems packet, CallbackInfo ci) {
        ContainerWindowBridge.afterWindowItems(packet, System.nanoTime());
    }

    @Inject(
        method = "handleSetSlot(Lnet/minecraft/network/play/server/S2FPacketSetSlot;)V",
        at = @At("HEAD"),
        require = 0)
    private void gtnhflow$onSetSlot(S2FPacketSetSlot packet, CallbackInfo ci) {
        ContainerWindowBridge.onSetSlot(packet, System.nanoTime());
    }

    @Inject(
        method = "handleSetSlot(Lnet/minecraft/network/play/server/S2FPacketSetSlot;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/entity/player/InventoryPlayer;setItemStack(Lnet/minecraft/item/ItemStack;)V",
            shift = At.Shift.AFTER),
        require = 0)
    private void gtnhflow$afterSetSlot(S2FPacketSetSlot packet, CallbackInfo ci) {
        ContainerWindowBridge.afterSetSlot(packet, System.nanoTime());
    }

    @Inject(
        method = "handleSetSlot(Lnet/minecraft/network/play/server/S2FPacketSetSlot;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/inventory/Container;putStackInSlot(ILnet/minecraft/item/ItemStack;)V",
            shift = At.Shift.AFTER),
        require = 0)
    private void gtnhflow$afterInventorySlot(S2FPacketSetSlot packet, CallbackInfo ci) {
        ContainerWindowBridge.afterInventorySlot(packet, System.nanoTime());
    }

    @Inject(
        method = "handleConfirmTransaction(Lnet/minecraft/network/play/server/S32PacketConfirmTransaction;)V",
        at = @At("RETURN"),
        require = 0)
    private void gtnhflow$onConfirmTransaction(S32PacketConfirmTransaction packetIn, CallbackInfo ci) {
        if (!MixinHookGateway.hasContainerHook()) {
            return;
        }
        ContainerWindowBridge.onConfirmTransaction(packetIn, System.nanoTime());
    }
}
