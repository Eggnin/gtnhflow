package com.gtnhflow.platform.ui.adapter;

import java.util.Optional;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiItemDrop.Source;

/** Main-thread read-only access. The host retains only the identity of each visible cell. */
public interface ViewerSource {
    int size(Source source);
    Optional<ItemKey> read(Source source, int index);
    Optional<ItemKey> draw(Source source, int index, int x, int y);
}
