package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.model.ItemKey;

/** Nested half-open clipping for all backends, including icon runs. Never depend on global GL state. */
final class PanelClip implements PanelCanvas {
    private final PanelCanvas root;
    final PanelRect bounds;

    PanelClip(PanelCanvas parent, PanelRect region) {
        if (parent instanceof PanelClip) {
            PanelClip clip = (PanelClip) parent;
            root = clip.root;
            bounds = clip.bounds.intersect(region);
        } else {
            root = parent;
            bounds = region;
        }
    }

    public void fill(int x, int y, int w, int h, int color) {
        int x1 = Math.max(bounds.x, x), y1 = Math.max(bounds.y, y);
        int x2 = Math.min(bounds.right(), x + w), y2 = Math.min(bounds.end(), y + h);
        if (x1 < x2 && y1 < y2) root.fill(x1, y1, x2 - x1, y2 - y1, color);
    }

    // Text and item sprites are atomic. Avoid half-glyphs and partially visible item renderers.
    public void text(String value, int x, int y, int color) {
        if (bounds.encloses(new PanelRect(x, y, width(value), lineHeight()))) root.text(value, x, y, color);
    }

    public boolean item(ItemKey key, int x, int y, int size) {
        return size > 0 && bounds.encloses(new PanelRect(x, y, size, size)) && root.item(key, x, y, size);
    }

    public int width(String value) { return root.width(value); }
    public String itemLabel(ItemKey key) { return root.itemLabel(key); }
    public int lineHeight() { return root.lineHeight(); }
}
