package com.gtnhflow.platform.perception.adapter;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;

import org.junit.jupiter.api.Test;

final class IronChestWindowAdapterTest {

    @Test
    void verifiesTheChestAndPlayerLayoutBeforeReadingContents() {
        IInventory player = untouched(40);
        for (int size : new int[] { 1, 45, 54, 81, 108 }) {
            IInventory source = untouched(size);
            List<Slot> slots = new ArrayList<>();
            for (int i = 0; i < size; i++) slots.add(slot(source, i, slots.size()));
            for (int i = 9; i < 36; i++) slots.add(slot(player, i, slots.size()));
            for (int i = 0; i < 9; i++) slots.add(slot(player, i, slots.size()));
            assertSame(source, IronChestWindowAdapter.chestInventory(slots, player));
            assertNull(IronChestWindowAdapter.chestInventory(slots, source));
            assertNull(IronChestWindowAdapter.chestInventory(slots, untouched(40)));
            // With one storage slot the first slot establishes the owner, so vary its capacity.
            slots.set(size - 1, slot(untouched(size == 1 ? 2 : size), size - 1, size - 1));
            assertNull(IronChestWindowAdapter.chestInventory(slots, player));
            slots.set(size - 1, slot(source, size - 1, size - 1));
            slots.set(size, slot(player, 10, size));
            assertNull(IronChestWindowAdapter.chestInventory(slots, player));
            slots.remove(size);
            assertNull(IronChestWindowAdapter.chestInventory(slots, player));
        }
    }

    private static Slot slot(IInventory inventory, int index, int number) {
        Slot slot = new Slot(inventory, index, 0, 0);
        slot.slotNumber = number;
        return slot;
    }

    private static IInventory untouched(int size) {
        return new InventoryBasic("test", true, size) {
            @Override
            public ItemStack getStackInSlot(int index) {
                throw new AssertionError("Cannot read slot " + index + " during identification");
            }
        };
    }
}
