package com.gtnhflow.platform.mixins.late.waila;

import net.minecraft.nbt.NBTTagCompound;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.gtnhflow.platform.mixins.WailaTelemetryExtractor;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import mcp.mobius.waila.api.impl.DataAccessorCommon;
import mcp.mobius.waila.network.Message0x02TENBTData;

/** Observe only the actual packet's HUD write. Do not cancel the handler or read HUD or world state. */
@Mixin(value = Message0x02TENBTData.class, remap = false)
public abstract class MixinWailaMessage0x02TENBTData {

    @WrapWithCondition(
        method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lmcp/mobius/waila/network/Message0x02TENBTData;)V",
        at = @At(
            value = "INVOKE",
            target = "Lmcp/mobius/waila/api/impl/DataAccessorCommon;setNBTData(Lnet/minecraft/nbt/NBTTagCompound;)V",
            ordinal = 0),
        remap = false,
        require = 0)
    private boolean gtnhflow$allowHudWrite(DataAccessorCommon accessor, NBTTagCompound tag) {
        return !WailaTelemetryExtractor.shouldSuppressHudUpdate(tag, System.nanoTime());
    }
}
