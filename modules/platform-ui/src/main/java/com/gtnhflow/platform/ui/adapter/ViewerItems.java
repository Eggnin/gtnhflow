package com.gtnhflow.platform.ui.adapter;

import java.util.List;
import java.util.Optional;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.GL11;

import codechicken.nei.ItemPanels;
import codechicken.nei.ItemsPanelGrid;
import codechicken.nei.NEIClientConfig;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.guihook.GuiContainerManager;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiItemDrop.Source;

/** The ordinary screen has no inventory window. Read the live viewer lists without invoking slot handlers. */
final class ViewerItems implements ViewerSource {
    private BookmarkGrid bookmarks;
    private List<ItemStack> items;

    private static boolean enabled(Source side) {
        return NEIClientConfig.isLoaded() && NEIClientConfig.isEnabled() && !NEIClientConfig.isHidden()
            && (side != Source.BOOKMARKS || !NEIClientConfig.isBookmarkPanelHidden());
    }

    /** Render the exact untagged registry variant, including multi-pass tints and native block models. */
    static boolean icon(ItemKey key, int x, int y, int size) {
        if (!NEIClientConfig.isLoaded() || key.equivalenceNbt().isPresent() || key.meta() >= Short.MAX_VALUE) return false;
        Item item = (Item) Item.itemRegistry.getObject(key.registryName());
        if (item == null || !key.registryName().equals(Item.itemRegistry.getNameForObject(item))) return false;
        GL11.glPushMatrix();
        try {
            GL11.glTranslatef(x, y, 0);
            GL11.glScalef(size / 16f, size / 16f, 1);
            GuiContainerManager.drawItem(0, 0, new ItemStack(item, 1, key.meta()), false, "");
            return true;
        } finally {
            GL11.glPopMatrix();
        }
    }

    private static List<ItemStack> catalog() {
        // A completed filter result may be waiting for the next native inventory window to refresh.
        ItemsPanelGrid grid = ItemPanels.itemPanel.getGrid();
        List<ItemStack> pending = grid.newItems;
        return pending != null ? pending : grid.getItems();
    }

    private static BookmarkGrid activeBookmarks() {
        ItemPanels.bookmarkPanel.update();
        return ItemPanels.bookmarkPanel.getGrid();
    }

    @Override
    public int size(Source side) {
        if (!enabled(side)) return 0;
        if (side == Source.CATALOG) {
            items = catalog();
            return items.size();
        }
        bookmarks = activeBookmarks();
        return bookmarks.size();
    }

    @Override
    public void endFrame() {
        bookmarks = null;
        items = null;
    }

    private ItemStack stack(Source side, int index, boolean paint) {
        if (index < 0 || !paint && !enabled(side)) return null;
        if (side == Source.BOOKMARKS) {
            BookmarkGrid grid = paint ? bookmarks : activeBookmarks();
            BookmarkItem bookmark = grid == null ? null : grid.getBookmarkItem(index);
            return bookmark == null ? null : bookmark.itemStack;
        }
        List<ItemStack> current = paint ? items : catalog();
        return current == null || index >= current.size() ? null : current.get(index);
    }

    @Override
    public Optional<ItemKey> read(Source side, int index) {
        return Optional.ofNullable(identity(stack(side, index, false), null));
    }

    private static ItemKey identity(ItemStack stack, ItemKey previous) {
        if (stack == null || stack.getItem() == null) return null;
        int meta = stack.getItemDamage();
        String id = Item.itemRegistry.getNameForObject(stack.getItem());
        if (meta < 0 || meta == Short.MAX_VALUE || id == null || id.trim().isEmpty()) return null;
        ItemKey key = new ItemKey(id, meta, stack.hasTagCompound()
            ? ViewerTag.digest(stack.getTagCompound(), previous == null ? null : previous.equivalenceNbt().orElse(null))
            : null);
        return key.equals(previous) ? previous : key;
    }

    @Override
    public Optional<ItemKey> draw(Source side, int index, int x, int y, ItemKey previous) {
        ItemStack stack = stack(side, index, true);
        ItemKey key = identity(stack, previous);
        if (key != null) {
            GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT
                | GL11.GL_TEXTURE_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_LIGHTING_BIT);
            try {
                GL11.glColor4f(1f, 1f, 1f, 1f);
                GuiContainerManager.drawItem(x, y, stack.copy(), false, "");
            } finally {
                GL11.glPopAttrib();
            }
        }
        return Optional.ofNullable(key);
    }
}
