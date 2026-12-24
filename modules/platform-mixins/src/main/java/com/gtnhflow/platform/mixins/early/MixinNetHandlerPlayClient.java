package com.gtnhflow.platform.mixins.early;

import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnhflow.platform.mixins.ContainerWindowBridge;
import com.gtnhflow.platform.mixins.MixinHookGateway;

/**
 * Ultra-thin early client mixin on {@link NetHandlerPlayClient#handleConfirmTransaction}.
 *
 * <p>
 * Purely observes immutable {@code (windowId, actionNumber, accepted)} values from incoming
 * {@link S32PacketConfirmTransaction} receipts after vanilla handling completes, never modifying
 * packet flow or player behavior (ARCHITECTURE_RULES.md §2.4, specs/platform-motor.md §3).
 */
@Mixin(NetHandlerPlayClient.class)
public abstract class MixinNetHandlerPlayClient {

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
