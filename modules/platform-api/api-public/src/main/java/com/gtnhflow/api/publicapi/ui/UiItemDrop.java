package com.gtnhflow.api.publicapi.ui;

import java.util.Objects;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.model.ItemKey;

/** Display identity only. The receiving control is UiCommand.commandId(). No quantity or permission is implied. */
public final class UiItemDrop {
    public enum Source { BOOKMARKS, CATALOG }

    private final Source source;
    private final ItemKey item;
    private final AsyncRequestVersion version;

    public UiItemDrop(Source source, ItemKey item, AsyncRequestVersion version) {
        this.source = Objects.requireNonNull(source, "source");
        this.item = Objects.requireNonNull(item, "item");
        this.version = Objects.requireNonNull(version, "version");
    }

    public Source source() { return source; }
    public ItemKey item() { return item; }
    public AsyncRequestVersion version() { return version; }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof UiItemDrop)) return false;
        UiItemDrop other = (UiItemDrop) obj;
        return source == other.source && item.equals(other.item) && version.equals(other.version);
    }

    @Override
    public int hashCode() { return Objects.hash(source, item, version); }
}
