package com.gtnhflow.platform.motor.adapter;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.tileentity.TileEntity;

import com.cleanroommc.modularui.factory.PosGuiData;
import com.cleanroommc.modularui.screen.GuiContainerWrapper;
import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.widgets.slot.ModularSlot;
import com.gtnewhorizons.modularui.common.internal.wrapper.BaseSlot;
import com.gtnewhorizons.modularui.common.internal.wrapper.ModularGui;
import com.gtnewhorizons.modularui.common.internal.wrapper.ModularUIContainer;
import com.gtnhflow.api.publicapi.perception.StoragePort;

import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicTank;
import gregtech.api.modularui2.CoverGuiData;
import gregtech.common.covers.CoverChest;
import gregtech.common.tileentities.storage.MTEDigitalChestBase;
import gregtech.common.tileentities.storage.MTEDigitalTankBase;
import gtPlusPlus.xmod.gregtech.common.tileentities.storage.MTETieredTank;

/**
 * GTNHRTS GtItemHolder/GtStorageTank: require the actual holder, face and backing handler.
 * MUI1 has no position payload, so only exact handler identity can bind its window.
 */
final class MachineStorageWindow {

    private MachineStorageWindow() {}

    /** Before display, MUI2 has assigned its id but may not yet have mounted the container. */
    static boolean acceptsScreen(GuiContainer screen, TileEntity tile, EntityPlayer player, StoragePort port) {
        if (tile == null || tile.isInvalid()) return false;
        Container window = screen.inventorySlots;
        if (window instanceof ModularUIContainer) {
            ModularUIContainer ui = (ModularUIContainer) window;
            return screen instanceof ModularGui && port != null && port.kind() == StoragePort.Kind.OUTPUT
                && !ui.getContext().isClientOnly() && ui.getContext().getPlayer() == player
                && !mapping(window, player.inventory, tile, port).isEmpty();
        }
        if (!(screen instanceof GuiContainerWrapper) || !(window instanceof ModularContainer)) return false;
        ModularContainer ui = (ModularContainer) window;
        if (ui.isClientOnly() || ui.getPlayer() != player || !(ui.getGuiData() instanceof PosGuiData)) return false;
        PosGuiData data = (PosGuiData) ui.getGuiData();
        if (data.getPlayer() != player || data.getTileEntity() != tile) return false;
        if (port == null || port.kind() != StoragePort.Kind.COVER) return !(data instanceof CoverGuiData);
        if (!(data instanceof CoverGuiData)) return false;
        CoverGuiData cover = (CoverGuiData) data;
        return !cover.isPopUp() && cover.getCover() instanceof CoverChest && cover.getCoverID() == cover.getCover().getCoverID()
            && cover.getSide().ordinal() == port.face().get().ordinal();
    }

    static long internalCount(TileEntity source, com.gtnhflow.api.publicapi.model.ItemKey item,
        java.util.function.Function<net.minecraft.item.ItemStack, java.util.Optional<com.gtnhflow.api.publicapi.model.ItemKey>> keys) {
        if (!(source instanceof IGregTechTileEntity)) return -1;
        IMetaTileEntity mte = ((IGregTechTileEntity) source).getMetaTileEntity();
        if (!(mte instanceof MTEDigitalChestBase)) return -1;
        MTEDigitalChestBase store = (MTEDigitalChestBase) mte;
        int count = store.getItemCount();
        return count == 0 || keys.apply(store.getItemStack())
            .filter(item::equals)
            .isPresent() ? count : -1;
    }

    static Map<Integer, Integer> mapping(Container window, InventoryPlayer bag, TileEntity tile, StoragePort port) {
        if (port == null || tile == null) return Collections.emptyMap();
        if (window instanceof ModularContainer) {
            ModularContainer ui = (ModularContainer) window;
            if (!ui.isInitialized() || ui.isClientOnly()
                || ui.getPlayer() == null
                || ui.getPlayer().inventory != bag
                || ui.getPlayer().openContainer != window
                || ui.getPlayer() != ui.getGuiData()
                    .getPlayer())
                return Collections.emptyMap();
        }
        Object handler;
        int size;
        switch (port.kind()) {
            case COVER:
                if (!(window instanceof ModularContainer)
                    || !(((ModularContainer) window).getGuiData() instanceof CoverGuiData))
                    return Collections.emptyMap();
                CoverGuiData cover = (CoverGuiData) ((ModularContainer) window).getGuiData();
                if (cover.isPopUp() || cover.getTileEntity() != tile
                    || !(cover.getCover() instanceof CoverChest)
                    || cover.getCoverID() != cover.getCover()
                        .getCoverID()
                    || cover.getSide()
                        .ordinal()
                        != port.face()
                            .get()
                            .ordinal())
                    return Collections.emptyMap();
                CoverChest storage = (CoverChest) cover.getCover();
                handler = storage.getItems();
                size = storage.getSlotCount();
                break;
            case OUTPUT:
            case TANK_WINDOW:
                if (!(tile instanceof IGregTechTileEntity)) return Collections.emptyMap();
                IMetaTileEntity machine = ((IGregTechTileEntity) tile).getMetaTileEntity();
                if (port.kind() == StoragePort.Kind.OUTPUT) {
                    if (!(machine instanceof MTEDigitalChestBase)) return Collections.emptyMap();
                } else if (!(machine instanceof MTEDigitalTankBase || machine instanceof MTETieredTank)
                    || ((MTEBasicTank) machine).getInputSlot() != 0
                    || ((MTEBasicTank) machine).getOutputSlot() != 1) {
                        return Collections.emptyMap();
                    }
                if (window instanceof ModularContainer) {
                    Object data = ((ModularContainer) window).getGuiData();
                    if (!(data instanceof PosGuiData) || data instanceof CoverGuiData
                        || ((PosGuiData) data).getTileEntity() != tile) return Collections.emptyMap();
                } else if (!(window instanceof ModularUIContainer) || ((ModularUIContainer) window).getContext()
                    .isClientOnly()) return Collections.emptyMap();
                handler = machine.getInventoryHandler();
                size = 2;
                break;
            default:
                return Collections.emptyMap();
        }
        if (handler == null || size < 1) return Collections.emptyMap();
        Map<Integer, Integer> result = new LinkedHashMap<>();
        for (int i = 0; i < window.inventorySlots.size(); i++) {
            Slot slot = window.getSlot(i);
            if (slot == null || slot.slotNumber != i) return Collections.emptyMap();
            if (playerSlot(slot, bag)) continue;
            if (slot instanceof BaseSlot) {
                BaseSlot actual = (BaseSlot) slot;
                if (actual.isPhantom() || !actual.isEnabled()) continue;
                if (actual.getItemHandler() != handler) return Collections.emptyMap();
            } else if (slot instanceof ModularSlot) {
                ModularSlot actual = (ModularSlot) slot;
                if (!actual.isInitialized()) return Collections.emptyMap();
                if (actual.isPhantom() || !actual.func_111238_b()) continue;
                if (actual.getItemHandler() != handler) return Collections.emptyMap();
            } else return Collections.emptyMap();
            int physical = slot.getSlotIndex();
            if (physical < 0 || physical >= size || result.put(physical, i) != null) return Collections.emptyMap();
        }
        return result.size() == size ? Collections.unmodifiableMap(result) : Collections.emptyMap();
    }

    static boolean playerSlot(Slot slot, InventoryPlayer bag) {
        int index = slot.getSlotIndex();
        if (index < 0 || index >= 36) return false;
        if (slot.inventory == bag || slot.isSlotInInventory(bag, index)) return true;
        if (slot instanceof BaseSlot) {
            Object handler = ((BaseSlot) slot).getItemHandler();
            return handler instanceof com.gtnewhorizons.modularui.api.forge.PlayerMainInvWrapper
                && ((com.gtnewhorizons.modularui.api.forge.PlayerMainInvWrapper) handler).getInventoryPlayer() == bag;
        }
        if (slot instanceof ModularSlot) {
            return bag.player != null && ModularWindowLayout.playerSlot(slot)
                && ModularWindowLayout.belongsTo(slot, bag.player);
        }
        return false;
    }
}
