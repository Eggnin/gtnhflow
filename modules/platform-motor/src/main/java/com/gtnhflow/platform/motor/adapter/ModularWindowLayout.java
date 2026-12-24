package com.gtnhflow.platform.motor.adapter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.cleanroommc.modularui.factory.PosGuiData;
import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.utils.item.SlotItemHandler;
import com.cleanroommc.modularui.widgets.slot.ModularSlot;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.motor.container.WindowLayout;

import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachineWithRecipe;
import gregtech.api.modularui2.CoverGuiData;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Slot;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

/** Isolated MUI2 linkage. Resolve the actual handler, never infer slot roles from the screen order. */
final class ModularWindowLayout {

    private ModularWindowLayout() {}

    static boolean supports(TileEntity tile) {
        if (!(tile instanceof IGregTechTileEntity) || tile.isInvalid()) return false;
        Object device = ((IGregTechTileEntity) tile).getMetaTileEntity();
        return device != null && device.getClass() == MTEBasicMachineWithRecipe.class;
    }

    static boolean playerSlot(Slot slot) {
        // isPlayerSlot(Slot) only inspects vanilla Slot.inventory. MUI2 wrappers use a dummy inventory.
        return ModularSlot.isPlayerSlot(slot)
            || (slot instanceof SlotItemHandler && ModularSlot.isPlayerSlot((SlotItemHandler) slot));
    }

    static boolean belongsTo(Slot slot, EntityPlayer player) {
        if (slot.inventory == player.inventory) return true;
        return slot instanceof SlotItemHandler && ModularSlot.getPlayerSlotPlayer((SlotItemHandler) slot) == player;
    }

    static Optional<WindowLayout> inspect(Object raw, BlockPos3 pos) {
        if (raw == null || raw.getClass() != ModularContainer.class) return Optional.empty();
        ModularContainer window = (ModularContainer) raw;
        if (!(window.getGuiData() instanceof PosGuiData) || window.getGuiData() instanceof CoverGuiData
            || !window.isInitialized() || window.isClientOnly()) return Optional.empty();
        PosGuiData data = (PosGuiData) window.getGuiData();
        EntityPlayer player = window.getPlayer();
        if (player == null || player != data.getPlayer() || player.openContainer != window || player.inventory == null
            || data.getX() != pos.x() || data.getY() != pos.y() || data.getZ() != pos.z()) return Optional.empty();
        World world = player.worldObj;
        if (world == null || world != data.getWorld() || !world.blockExists(pos.x(), pos.y(), pos.z())) return Optional.empty();
        TileEntity tile = data.getTileEntity();
        if (!(tile instanceof IGregTechTileEntity) || tile.isInvalid() || tile.getWorldObj() != world
            || tile.xCoord != pos.x() || tile.yCoord != pos.y() || tile.zCoord != pos.z()) return Optional.empty();
        IGregTechTileEntity base = (IGregTechTileEntity) tile;
        if (!(base.getMetaTileEntity() instanceof MTEBasicMachineWithRecipe)) return Optional.empty();
        MTEBasicMachineWithRecipe device = (MTEBasicMachineWithRecipe) base.getMetaTileEntity();
        if (device.getClass() != MTEBasicMachineWithRecipe.class || device.getBaseMetaTileEntity() != base
            || device.mOutputItems == null || device.inventoryHandler == null || device.mOutputItems.length != 1
            || device.mInputSlotCount <= 0 || device.mInputSlotCount > 36) return Optional.empty();
        Map<Integer, Integer> inputs = new LinkedHashMap<>();
        Map<Integer, Integer> outputs = new LinkedHashMap<>();
        Map<Integer, Integer> backpack = new LinkedHashMap<>();
        for (int i = 0; i < window.inventorySlots.size(); i++) {
            Object entry = window.inventorySlots.get(i);
            if (!(entry instanceof ModularSlot)) return Optional.empty();
            ModularSlot slot = (ModularSlot) entry;
            int index = slot.getSlotIndex();
            if (slot.slotNumber != i || !slot.isInitialized()) return Optional.empty();
            if (playerSlot(slot)) {
                if (!belongsTo(slot, player) || slot.isPhantom() || !slot.func_111238_b()
                    || index < 0 || index >= 36 || backpack.put(index, i) != null) return Optional.empty();
                continue;
            }
            if (slot.isPhantom() || !slot.func_111238_b() || slot.getItemHandler() != device.inventoryHandler
                || index == device.getCircuitSlot() || index == device.getSpecialSlotIndex()) continue;
            if (index >= device.getInputSlot() && index - device.getInputSlot() < device.mInputSlotCount) {
                if (!slot.isCanPut() || inputs.put(index, i) != null) return Optional.empty();
            } else if (index == device.getOutputSlot()) {
                if (!slot.isCanTake() || slot.isCanPut() || outputs.put(index, i) != null) return Optional.empty();
            }
        }
        if (inputs.size() != device.mInputSlotCount || outputs.size() != 1 || backpack.size() != 36) {
            return Optional.empty();
        }
        return Optional.of(new WindowLayout(pos, window.inventorySlots.size(), inputs, outputs, backpack));
    }
}
