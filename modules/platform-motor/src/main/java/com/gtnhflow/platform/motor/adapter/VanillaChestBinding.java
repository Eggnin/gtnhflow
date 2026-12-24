package com.gtnhflow.platform.motor.adapter;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerChest;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryLargeChest;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.motor.container.ChestOpenSequence;

/** Capture only the actual footprint for this use. InventoryBasic itself has no location. */
final class VanillaChestBinding {
    private static final BlockFace[] SIDES = { BlockFace.NORTH, BlockFace.SOUTH, BlockFace.WEST, BlockFace.EAST };
    private final TileEntityChest first;
    private final TileEntityChest second;
    private final BlockPos3 other;
    private final int metadata;
    private final Block block;
    private final ChestOpenSequence opening;

    private VanillaChestBinding(TileEntityChest first, TileEntityChest second, BlockPos3 other, BlockPos3 position,
        BlockFace face) {
        this.first = first;
        this.second = second;
        this.other = other;
        block = first.getBlockType();
        metadata = first.getBlockMetadata();
        opening = new ChestOpenSequence(position, other, face, Block.getIdFromBlock(block), metadata);
    }

    static VanillaChestBinding prepare(Minecraft mc, TileEntity source, TargetRef target, BlockFace face) {
        if (source == null || source.getClass() != TileEntityChest.class || face == null) return null;
        TileEntityChest chest = (TileEntityChest)source;
        String key = target.resourceKey().namespace();
        boolean paired = key.equals("container.double_chest") || key.equals("container.double_trapped_chest");
        boolean trapped = key.equals("container.trapped_chest") || key.equals("container.double_trapped_chest");
        Block type = trapped ? Blocks.trapped_chest : Blocks.chest;
        BlockPos3 pos = target.position();
        if (chest.getBlockType() != type || chest.numPlayersUsing != 0
            || StorageWindowTransport.loaded(mc, pos) != source) return null;
        BlockPos3 partner = null;
        TileEntityChest second = null;
        for (BlockFace side : SIDES) {
            BlockPos3 cell = pos.offset(side);
            if (!mc.theWorld.blockExists(cell.x(), cell.y(), cell.z())) return null;
            if (mc.theWorld.getBlock(cell.x(), cell.y(), cell.z()) != type) continue;
            TileEntity other = StorageWindowTransport.loaded(mc, cell);
            if (!paired || partner != null || other == null || other.getClass() != TileEntityChest.class
                || other == source || other.getBlockType() != type || ((TileEntityChest)other).numPlayersUsing != 0) {
                return null;
            }
            partner = cell;
            second = (TileEntityChest)other;
        }
        return paired == (second != null) ? new VanillaChestBinding(chest, second, partner, pos, face) : null;
    }

    ChestOpenSequence opening() { return opening; }

    boolean matches(Minecraft mc, Container window, TileEntity source, TargetRef target) {
        if (window.getClass() != ContainerChest.class || source != first || first.isInvalid()
            || first.getBlockType() != block || first.getBlockMetadata() != metadata || first.numPlayersUsing != 1
            || !target.position().equals(opening.returnedPosition())) return false;
        if (second != null && (StorageWindowTransport.loaded(mc, other) != second
            || second.getBlockType() != block || second.numPlayersUsing != 1)) return false;
        IInventory inventory = ((ContainerChest)window).getLowerChestInventory();
        if (inventory == null || inventory.getSizeInventory() != (second == null ? 27 : 54)) return false;
        if (inventory.getClass() == InventoryBasic.class) return true;
        if (second == null) return inventory == first;
        if (!(inventory instanceof InventoryLargeChest)) return false;
        InventoryLargeChest pair = (InventoryLargeChest)inventory;
        return pair.isPartOfLargeChest(first) && pair.isPartOfLargeChest(second);
    }
}
