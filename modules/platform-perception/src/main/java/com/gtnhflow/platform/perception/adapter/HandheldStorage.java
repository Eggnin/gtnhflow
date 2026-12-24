package com.gtnhflow.platform.perception.adapter;

import java.util.Objects;
import java.util.Optional;

import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidContainerRegistry;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidContainerItem;
import net.minecraftforge.oredict.OreDictionary;

import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.perception.CarrierFill;

import appeng.api.AEApi;
import appeng.api.features.IWirelessTermHandler;
import gregtech.api.util.GTUtility;

/** No inventory scan or slot switches. Only the item selected by the player participates. */
final class HandheldStorage {

    private final OptionalBridge<Wireless> wireless = new OptionalBridge<>(
        "wireless_inventory",
        "appliedenergistics2",
        Wireless::new);
    private final OptionalBridge<CellReader> cells = new OptionalBridge<>("fluid_cells", "gregtech", CellReader::new);

    PerceptionAdapterStatus wirelessStatus() {
        return wireless.status();
    }

    PerceptionAdapterStatus cellStatus() {
        return cells.status();
    }

    long token(InventoryPlayer inventory) {
        return wireless.read(reader -> reader.token(inventory), 0L);
    }

    static boolean sameLink(ItemStack first, ItemStack second) {
        if (first == null || second == null || !first.isItemEqual(second)) return false;
        IWirelessTermHandler handler = AEApi.instance()
            .registries()
            .wireless()
            .getWirelessTerminalHandler(first);
        if (handler == null) return false;
        String id = handler.getEncryptionKey(first);
        return id != null && !id.isEmpty() && id.equals(handler.getEncryptionKey(second));
    }

    private static final class Wireless {

        private int slot = -1;
        private Item type;
        private String link;
        private long serial;

        long token(InventoryPlayer inventory) {
            ItemStack stack = inventory == null ? null : inventory.getCurrentItem();
            String name = stack == null || stack.getItem() == null ? ""
                : stack.getItem()
                    .getClass()
                    .getName();
            boolean supported = "appeng.items.tools.powered.ToolWirelessTerminal".equals(name)
                || "net.p455w0rd.wirelesscraftingterminal.items.ItemWirelessCraftingTerminal".equals(name)
                || "com.glodblock.github.common.item.ItemWirelessUltraTerminal".equals(name);
            IWirelessTermHandler handler = !supported ? null
                : AEApi.instance()
                    .registries()
                    .wireless()
                    .getWirelessTerminalHandler(stack);
            String next = handler == null ? null : handler.getEncryptionKey(stack);
            if (next == null || next.isEmpty() || stack.stackSize != 1) {
                link = null;
                type = null;
                slot = -1;
                return 0;
            }
            // The network link is only compared here. It never leaves this adapter or enters logs.
            if (slot != inventory.currentItem || type != stack.getItem() || !Objects.equals(next, link)) {
                slot = inventory.currentItem;
                type = stack.getItem();
                link = next;
                serial++;
            }
            return serial;
        }
    }

    Optional<CarrierFill> conversion(InventoryPlayer bag, FluidKey fluid, Mc1710ItemKeyAdapter keys, int slot) {
        if (bag == null || fluid.equivalenceNbt()
            .isPresent() || slot < -1 || slot > 8) return Optional.empty();
        int index = slot < 0 ? bag.currentItem : slot;
        ItemStack held = bag.getStackInSlot(index);
        if (held == null || held.stackSize <= 0 || held.stackSize > 64) return Optional.empty();
        ItemKey empty = keys.fromItemStack(held)
            .orElse(null);
        if (empty == null) return Optional.empty();
        ItemStack single = held.copy();
        single.stackSize = 1;
        FluidStack dose = FluidRegistry.getFluidStack(fluid.registryName(), 1000);
        if (dose == null) return Optional.empty();
        ItemStack result;
        if (single.getItem() == Items.bucket) {
            if (!"water".equals(fluid.registryName())) return Optional.empty();
            result = FluidContainerRegistry.fillFluidContainer(dose, single);
        } else {
            String name = empty.registryName();
            if (!name.startsWith("IC2:") && !name.startsWith("gregtech:")) return Optional.empty();
            boolean standard = "IC2:itemCellEmpty".equals(name) || "IC2:itemFluidCell".equals(name);
            for (int ore : OreDictionary.getOreIDs(single)) {
                standard |= "cellEmpty".equals(OreDictionary.getOreName(ore));
            }
            if (!standard) return Optional.empty();
            result = cells.read(reader -> reader.fill(single, dose), null);
        }
        if (result == null || result.stackSize != 1) return Optional.empty();
        FluidStack actual = contained(result.copy());
        if (actual == null || actual.amount != 1000
            || !keys.fromFluidStack(actual)
                .filter(fluid::equals)
                .isPresent()) {
            return Optional.empty();
        }
        return keys.fromItemStack(result)
            .filter(key -> !key.equals(empty))
            .map(key -> new CarrierFill(index, empty, key, fluid, held.stackSize, 1000));
    }

    private FluidStack contained(ItemStack stack) {
        if (stack.getItem() instanceof IFluidContainerItem) {
            return ((IFluidContainerItem) stack.getItem()).getFluid(stack);
        }
        FluidStack fluid = FluidContainerRegistry.getFluidForFilledItem(stack);
        return fluid != null ? fluid : cells.read(reader -> GTUtility.getFluidForFilledItem(stack, true), null);
    }

    private static final class CellReader {

        ItemStack fill(ItemStack single, FluidStack fluid) {
            if (GTUtility.getFluidForFilledItem(single.copy(), true) != null) return null;
            if (single.getItem() instanceof IFluidContainerItem) {
                IFluidContainerItem item = (IFluidContainerItem) single.getItem();
                if (item.getCapacity(single) != 1000 || item.getFluid(single) != null) return null;
                return item.fill(single, fluid.copy(), true) == 1000 ? single : null;
            }
            return GTUtility.fillFluidContainer(fluid.copy(), single, false, false);
        }
    }
}
