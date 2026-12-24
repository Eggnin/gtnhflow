package com.gtnhflow.platform.ui.adapter;

import java.util.List;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.GL11;

import codechicken.nei.ItemPanels;
import codechicken.nei.ItemsPanelGrid;
import codechicken.nei.NEIClientConfig;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.guihook.GuiContainerManager;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiItemDrop.Source;

/** The ordinary screen has no inventory window. Read the live viewer lists without invoking slot handlers. */
final class ViewerItems {
    private ViewerItems() {}

    private static boolean enabled(Source side) {
        return NEIClientConfig.isLoaded() && NEIClientConfig.isEnabled() && !NEIClientConfig.isHidden()
            && (side != Source.BOOKMARKS || !NEIClientConfig.isBookmarkPanelHidden());
    }

    private static List<ItemStack> catalog() {
        // A completed filter result may be waiting for the next native inventory window to refresh.
        ItemsPanelGrid grid = ItemPanels.itemPanel.getGrid();
        List<ItemStack> pending = grid.newItems;
        return pending != null ? pending : grid.getItems();
    }

    static int size(Source side) {
        if (!enabled(side)) return 0;
        if (side == Source.CATALOG) return catalog().size();
        // BookmarkPanel.update selects the active namespace. It never edits the bookmark list.
        ItemPanels.bookmarkPanel.update();
        return ItemPanels.bookmarkPanel.getGrid().size();
    }

    private static ItemStack stack(Source side, int index) {
        if (index < 0) return null;
        if (side == Source.BOOKMARKS) {
            BookmarkItem bookmark = ItemPanels.bookmarkPanel.getGrid().getBookmarkItem(index);
            return bookmark == null ? null : bookmark.itemStack;
        }
        List<ItemStack> items = catalog();
        return index >= items.size() ? null : items.get(index);
    }

    static ItemKey read(Source side, int index, boolean paint, int x, int y) {
        if (!paint && index >= size(side)) return null;
        ItemStack stack = stack(side, index);
        if (stack == null || stack.getItem() == null) return null;
        int meta = stack.getItemDamage();
        String id = Item.itemRegistry.getNameForObject(stack.getItem());
        if (meta < 0 || meta == Short.MAX_VALUE || id == null || id.trim().isEmpty()) return null;
        ItemKey key = new ItemKey(id, meta, stack.hasTagCompound() ? ViewerTag.digest(stack.getTagCompound()) : null);
        if (paint) {
            GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT
                | GL11.GL_TEXTURE_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_LIGHTING_BIT);
            try {
                GL11.glColor4f(1f, 1f, 1f, 1f);
                GuiContainerManager.drawItem(x, y, stack.copy(), false, "");
            } finally {
                GL11.glPopAttrib();
            }
        }
        return key;
    }
}
