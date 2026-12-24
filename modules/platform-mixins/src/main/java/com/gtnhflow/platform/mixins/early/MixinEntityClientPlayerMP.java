package com.gtnhflow.platform.mixins.early;

import net.minecraft.client.entity.EntityClientPlayerMP;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnhflow.platform.mixins.ContainerWindowBridge;
import com.gtnhflow.platform.mixins.MixinHookGateway;

/**
 * Ultra-thin early client mixin on {@link EntityClientPlayerMP#closeScreenNoPacket()}.
 *
 * <p>
 * Both client-initiated {@code closeScreen()} and server-initiated {@code S2EPacketCloseWindow}
 * funnel through {@code closeScreenNoPacket()} before {@code openContainer} is reset to
 * {@code inventoryContainer}. Forwards the closing {@code windowId} without altering vanilla close
 * semantics (ARCHITECTURE_RULES.md §2.4).
 */
@Mixin(EntityClientPlayerMP.class)
public abstract class MixinEntityClientPlayerMP {

    @Inject(method = "closeScreenNoPacket()V", at = @At("HEAD"), require = 0)
    private void gtnhflow$onCloseScreenNoPacket(CallbackInfo ci) {
        if (!MixinHookGateway.hasContainerHook()) {
            return;
        }
        EntityClientPlayerMP self = (EntityClientPlayerMP) (Object) this;
        ContainerWindowBridge.onPlayerCloseScreen(self.openContainer, System.nanoTime());
    }
}
