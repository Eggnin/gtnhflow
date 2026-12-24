package com.gtnhflow.platform.ui.adapter;

import codechicken.nei.ItemPanels;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import com.gtnhflow.api.publicapi.model.ItemKey;

/** Passive item/bookmark panel lookup. A drag conveys identity only, never inventory or permission. */
final class ViewerItems {
    private ViewerItems() {}

    static ItemKey read() {
        ItemStack right = ItemPanels.itemPanel.draggedStack;
        ItemStack left = ItemPanels.bookmarkPanel.draggedStack;
        if (right != null && left != null) throw new IllegalStateException("Ambiguous item drag");
        ItemStack stack = right == null ? left : right;
        if (stack == null) return null;
        if (stack.hasTagCompound() || stack.getItem() == null || stack.getItemDamage() < 0
            || stack.getItemDamage() == Short.MAX_VALUE) return null;
        String id = Item.itemRegistry.getNameForObject(stack.getItem());
        return id == null || id.trim().isEmpty() ? null : new ItemKey(id, stack.getItemDamage());
    }
}
