package com.gtnhflow.platform.motor.adapter;

import java.lang.ref.WeakReference;

import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerChest;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryLargeChest;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;

/**
 * An ordinary S2D InventoryBasic has no location. Only real backing tiles can qualify.
 * Observing a manually opened, tile-backed window proves capability, never ownership.
 */
final class VanillaChestBinding {

    private WeakReference<TileEntity> first = new WeakReference<>(null);
    private WeakReference<TileEntity> second = new WeakReference<>(null);

    void observe(Minecraft mc) {
        if (mc.thePlayer == null || !(mc.thePlayer.openContainer instanceof ContainerChest)) return;
        ContainerChest window = (ContainerChest) mc.thePlayer.openContainer;
        if (window.getClass() != ContainerChest.class || window.windowId <= 0) return;
        IInventory inventory = window.getLowerChestInventory();
        if (inventory instanceof TileEntityChest) {
            first = new WeakReference<>((TileEntity) inventory);
            second.clear();
        } else if (inventory instanceof InventoryLargeChest && mc.theWorld != null) {
            InventoryLargeChest pair = (InventoryLargeChest) inventory;
            TileEntity a = null;
            for (Object tile : mc.theWorld.loadedTileEntityList) {
                if (!(tile instanceof TileEntityChest) || !pair.isPartOfLargeChest((IInventory) tile)) continue;
                if (a != null) {
                    first = new WeakReference<>(a);
                    second = new WeakReference<>((TileEntity) tile);
                    break;
                }
                a = (TileEntity) tile;
            }
        }
    }

    boolean proven(Minecraft mc, TileEntity source, TargetRef target) {
        if (!(source instanceof TileEntityChest) || source != first.get() && source != second.get()) return false;
        boolean paired = target.resourceKey()
            .namespace()
            .startsWith("container.double_");
        if (!paired) return source == first.get() && second.get() == null;
        TileEntity other = source == first.get() ? second.get() : first.get();
        if (other == null || other == source
            || source.yCoord != other.yCoord
            || Math.abs(source.xCoord - other.xCoord) + Math.abs(source.zCoord - other.zCoord) != 1
            || source.getBlockType() != other.getBlockType()) return false;
        return StorageWindowTransport.loaded(mc, new BlockPos3(other.xCoord, other.yCoord, other.zCoord)) == other;
    }

    boolean matches(Minecraft mc, Container window, TileEntity source, TargetRef target) {
        if (window.getClass() != ContainerChest.class || !proven(mc, source, target)) return false;
        IInventory inventory = ((ContainerChest) window).getLowerChestInventory();
        if (inventory == source) return inventory.getSizeInventory() == 27;
        if (!(inventory instanceof InventoryLargeChest) || inventory.getSizeInventory() != 54
            || first.get() == null
            || second.get() == null) return false;
        InventoryLargeChest pair = (InventoryLargeChest) inventory;
        return pair.isPartOfLargeChest((IInventory) first.get()) && pair.isPartOfLargeChest((IInventory) second.get());
    }
}
