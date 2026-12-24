package com.gtnhflow.platform.ui.adapter;

import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;

import com.gtnhflow.api.publicapi.model.ItemKey;

/** Per-screen capability isolation. Library-dependent classes link only when requested. */
public final class ClientUiLibraries {
    private final Thread owner = Thread.currentThread();
    private final BiConsumer<String, Throwable> failure;
    private final Function<String, String> version;
    private boolean iconsDisabled, dragDisabled;
    private boolean iconsChecked, dragChecked;

    public ClientUiLibraries(BiConsumer<String, Throwable> failure) {
        this(failure, id -> {
            ModContainer mod = Loader.instance().getIndexedModList().get(id);
            return mod == null ? null : mod.getVersion();
        });
    }

    ClientUiLibraries(BiConsumer<String, Throwable> failure, Function<String, String> version) {
        this.failure = Objects.requireNonNull(failure);
        this.version = Objects.requireNonNull(version);
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("Client UI requires the screen thread");
    }

    public boolean drawItem(ItemKey item, int x, int y, int size) {
        requireOwner();
        if (iconsDisabled || size <= 0 || item.equivalenceNbt().isPresent()) return false;
        try {
            if (!iconsChecked) {
                check("modularui2", "2.3.97-1.7.10");
                iconsChecked = true;
            }
            return AtlasIcons.draw(item, x, y, size);
        } catch (RuntimeException | LinkageError error) {
            iconsDisabled = true;
            failure.accept("UI_ITEM_RENDERER_UNAVAILABLE", error);
            return false;
        }
    }

    /** Only call from the active viewer's drop callback. Never poll global drag state during draw. */
    public Optional<ItemKey> draggedItem() {
        requireOwner();
        if (dragDisabled) return Optional.empty();
        try {
            if (!dragChecked) {
                check("NotEnoughItems", "2.8.176-GTNH");
                dragChecked = true;
            }
            return Optional.ofNullable(ViewerItems.read());
        } catch (RuntimeException | LinkageError error) {
            dragDisabled = true;
            failure.accept("UI_VIEWER_DRAG_UNAVAILABLE", error);
            return Optional.empty();
        }
    }

    private void check(String id, String expected) {
        if (!expected.equals(version.apply(id))) throw new IllegalStateException("Missing or unsupported " + id);
    }
}
