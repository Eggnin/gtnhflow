package com.gtnhflow.platform.ui.adapter;

import java.util.Optional;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiItemDrop.Source;

/** Main-thread read-only access. The host retains only the identity of each visible cell. */
public interface ViewerSource {
    /** Acquire one list per side for painting. A read for actual input must consult the live list. */
    int size(Source source);
    default void endFrame() {}
    Optional<ItemKey> read(Source source, int index);
    Optional<ItemKey> draw(Source source, int index, int x, int y, ItemKey previous);
}
