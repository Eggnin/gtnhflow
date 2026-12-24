package com.gtnhflow.platform.ui.adapter;

import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.item.Item;
import net.minecraft.util.IIcon;
import net.minecraft.util.ResourceLocation;

import com.cleanroommc.modularui.drawable.GuiDraw;
import com.gtnhflow.api.publicapi.model.ItemKey;

/** Draw simple atlas icons only. Do not construct a guessed stack or invoke a custom stack renderer. */
final class AtlasIcons {
    private AtlasIcons() {}

    static boolean draw(ItemKey key, int x, int y, int size) {
        Item item = (Item) Item.itemRegistry.getObject(key.registryName());
        if (item == null || !key.registryName().equals(Item.itemRegistry.getNameForObject(item))
            || item.requiresMultipleRenderPasses()) return false;
        int atlas = item.getSpriteNumber();
        if (atlas != 0 && atlas != 1) return false;
        IIcon icon = item.getIconFromDamage(key.meta());
        if (icon == null) return false;
        ResourceLocation texture = atlas == 0 ? TextureMap.locationBlocksTexture : TextureMap.locationItemsTexture;
        GuiDraw.drawTexture(texture, x, y, x + size, y + size,
            icon.getMinU(), icon.getMinV(), icon.getMaxU(), icon.getMaxV());
        return true;
    }
}
