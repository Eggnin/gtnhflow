package com.gtnhflow.platform.ui.adapter;

import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiItemDrop.Source;

/** Per-screen capability isolation. Library-dependent classes link only when requested. */
public final class ClientUiLibraries implements ViewerSource {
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

    @Override
    public int size(Source source) {
        requireOwner();
        if (dragDisabled) return 0;
        try {
            verifyViewer();
            return ViewerItems.size(source);
        } catch (RuntimeException | LinkageError error) {
            disableViewer(error);
            return 0;
        }
    }

    @Override
    public Optional<ItemKey> read(Source source, int index) {
        return lookup(source, index, false, 0, 0);
    }

    @Override
    public Optional<ItemKey> draw(Source source, int index, int x, int y) {
        return lookup(source, index, true, x, y);
    }

    private Optional<ItemKey> lookup(Source source, int index, boolean paint, int x, int y) {
        requireOwner();
        if (dragDisabled) return Optional.empty();
        try {
            verifyViewer();
            return Optional.ofNullable(ViewerItems.read(source, index, paint, x, y));
        } catch (RuntimeException | LinkageError error) {
            disableViewer(error);
            return Optional.empty();
        }
    }

    private void verifyViewer() {
        if (!dragChecked) {
            check("NotEnoughItems", "2.8.176-GTNH");
            dragChecked = true;
        }
    }

    private void disableViewer(Throwable error) {
        dragDisabled = true;
        failure.accept("UI_VIEWER_DRAG_UNAVAILABLE", error);
    }

    private void check(String id, String expected) {
        if (!expected.equals(version.apply(id))) throw new IllegalStateException("Missing or unsupported " + id);
    }
}
