package com.gtnhflow.platform.ui;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;

import org.lwjgl.opengl.GL11;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.platform.ui.adapter.ClientUiLibraries;

final class GameCanvas implements PanelCanvas, AutoCloseable {
    private final FontRenderer font;
    private final ClientUiLibraries libraries;
    private boolean filling;

    GameCanvas(FontRenderer font) {
        this(font, null);
    }

    GameCanvas(FontRenderer font, ClientUiLibraries libraries) {
        this.font = font;
        this.libraries = libraries;
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT
            | GL11.GL_TEXTURE_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        GL11.glAlphaFunc(GL11.GL_GREATER, 0.0f);
    }

    @Override
    public void fill(int x, int y, int width, int height, int argb) {
        if (width <= 0 || height <= 0) return;
        Tessellator batch = Tessellator.instance;
        if (!filling) {
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            batch.startDrawingQuads();
            filling = true;
        }
        batch.setColorRGBA_I(argb, argb >>> 24);
        batch.addVertex(x + width, y, 0);
        batch.addVertex(x, y, 0);
        batch.addVertex(x, y + height, 0);
        batch.addVertex(x + width, y + height, 0);
    }

    @Override
    public void flush() {
        if (filling) {
            filling = false;
            Tessellator.instance.draw();
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_BLEND);
        }
    }

    @Override
    public void text(String value, int x, int y, int argb) {
        flush();
        // 1.7.10 renderCharAtPos falls back to Unicode pages for CJK even with unicodeFlag off.
        font.drawString(value, x, y, argb);
    }

    @Override
    public boolean item(ItemKey key, int x, int y, int size) {
        if (libraries == null) return false;
        flush();
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT | GL11.GL_TEXTURE_BIT | GL11.GL_COLOR_BUFFER_BIT
            | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_LIGHTING_BIT);
        try {
            GL11.glColor4f(1f, 1f, 1f, 1f);
            return libraries.drawItem(key, x, y, size);
        } finally {
            GL11.glPopAttrib();
        }
    }

    @Override
    public String itemLabel(ItemKey key) {
        return libraries == null ? key.toString() : libraries.label(key);
    }

    @Override
    public int width(String value) {
        return font.getStringWidth(value);
    }

    @Override
    public int lineHeight() {
        return font.FONT_HEIGHT;
    }

    @Override
    public void close() {
        try {
            flush();
        } finally {
            GL11.glPopAttrib();
        }
    }
}
