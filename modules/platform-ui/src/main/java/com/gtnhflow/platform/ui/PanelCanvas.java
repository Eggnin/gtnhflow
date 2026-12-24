package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.model.ItemKey;

/** All coordinates and font metrics are in scaled GUI pixels. Text starts at its top left. */
public interface PanelCanvas {
    void fill(int x, int y, int width, int height, int argb);

    void text(String value, int x, int y, int argb);

    /** A renderer may decline a preview (for example a tag-dependent icon or a headless canvas). */
    default boolean item(ItemKey key, int x, int y, int size) { return false; }

    /** Human-readable caption only. Identity and all comparisons still use the complete key. */
    default String itemLabel(ItemKey key) { return key.toString(); }

    /** Complete any pending primitives before an external renderer draws. */
    default void flush() {}

    int width(String value);

    int lineHeight();
}
