package com.gtnhflow.platform.motor.adapter;

import java.lang.reflect.Method;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;

import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.platform.motor.container.AtomicExecutionCoordinator;
import com.gtnhflow.platform.motor.container.WindowTransport;

/**
 * Functional Storage 1.2.5 resolves left clicks from the look vector and right clicks
 * from quantized packet coordinates. Check the same public slot resolver in both cases.
 */
final class DrawerAim {

    private DrawerAim() {}

    static MovingObjectPosition find(Minecraft mc, ContainerInventorySnapshot view, BlockFace face,
        Map<String, String> params, boolean actualLook) {
        BlockPos3 pos = view.targetRef()
            .position();
        Block block = mc.theWorld.getBlock(pos.x(), pos.y(), pos.z());
        int meta = mc.theWorld.getBlockMetadata(pos.x(), pos.y(), pos.z());
        CarrierFill fill = FluidTransferVerifier.parse(params);
        ItemKey item = AtomicExecutionCoordinator.parseItemKey(params);
        try {
            if (actualLook) {
                MovingObjectPosition hit = mc.thePlayer.rayTrace(mc.playerController.getBlockReachDistance(), 1F);
                if (!matches(hit, pos, face)) return null;
                Method resolver = block.getClass()
                    .getMethod("getHitSlot", World.class, int.class, int.class, int.class, EntityPlayer.class);
                int index = (Integer) resolver.invoke(block, mc.theWorld, pos.x(), pos.y(), pos.z(), mc.thePlayer);
                return wanted(view, index, item, null) ? hit : null;
            }
            Method resolver = block.getClass()
                .getMethod("getHitSlot", int.class, int.class, double.class, double.class, double.class);
            for (float u : new float[] { 0.25F, 0.75F, 0.5F }) for (float v : new float[] { 0.25F, 0.75F, 0.5F }) {
                float[] xyz = DirectBlockStorageAdapter.drawerFaceHitPoint(face.ordinal(), u, v, false);
                MovingObjectPosition hit = NativeBlockTransfers.ray(mc, pos, face, xyz[0], xyz[1], xyz[2]);
                if (!matches(hit, pos, face)) continue;
                int index = (Integer) resolver.invoke(
                    block,
                    meta,
                    face.ordinal(),
                    coordinate(hit.hitVec.xCoord - pos.x(), fill != null),
                    coordinate(hit.hitVec.yCoord - pos.y(), fill != null),
                    coordinate(hit.hitVec.zCoord - pos.z(), fill != null));
                if (wanted(view, index, item, fill)) return hit;
            }
            return null;
        } catch (ReflectiveOperationException ex) {
            throw new WindowTransport.NotSent("无法核实目标格的公开命中点接口");
        }
    }

    private static double coordinate(double value, boolean packet) {
        return packet ? ((int) ((float) value * 16F)) / 16.0 : value;
    }

    private static boolean matches(MovingObjectPosition hit, BlockPos3 pos, BlockFace face) {
        return hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK
            && hit.blockX == pos.x()
            && hit.blockY == pos.y()
            && hit.blockZ == pos.z()
            && hit.sideHit == face.ordinal();
    }

    private static boolean wanted(ContainerInventorySnapshot view, int index, ItemKey item, CarrierFill fill) {
        if (fill != null) {
            for (FluidSlotSnapshot tank : view.fluidSlots()) {
                if (tank.tankIndex() == index && fill.fluid()
                    .equals(
                        tank.fluidKey()
                            .orElse(null))
                    && tank.amountMb() >= fill.amountMb()) return true;
            }
        } else if (item != null) {
            for (SlotSnapshot row : view.itemSlots()) {
                if (row.slotIndex() == index && item.equals(
                    row.itemKey()
                        .orElse(null))
                    && row.count() > 0) return true;
            }
        }
        return false;
    }
}
