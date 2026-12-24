package com.gtnhflow.platform.ui.adapter;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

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
    private boolean iconsChecked;
    private boolean viewerIconsChecked, viewerIcons;
    private ViewerSource viewer;
    private final EnumSet<Source> failed = EnumSet.noneOf(Source.class);
    private final Map<ItemKey, String> labels = new LinkedHashMap<>();
    private boolean nameFailure;

    /** Resolve a name only for an exact untagged display key. Never look up a player's live slots. */
    public String label(ItemKey key) {
        requireOwner();
        if (key.equivalenceNbt().isPresent() || key.meta() >= Short.MAX_VALUE) return key.toString();
        if (labels.size() >= 512) labels.clear();
        return labels.computeIfAbsent(key, value -> {
            try {
                Item item = (Item) Item.itemRegistry.getObject(value.registryName());
                if (item != null && value.registryName().equals(Item.itemRegistry.getNameForObject(item))) {
                    String name = new ItemStack(item, 1, value.meta()).getDisplayName();
                    if (name != null && !name.trim().isEmpty()) return name.replaceAll("§.", "");
                }
            } catch (RuntimeException | LinkageError error) {
                if (!nameFailure) failure.accept("ITEM_LABEL_UNAVAILABLE", error);
                nameFailure = true;
            }
            return value.toString();
        });
    }

    public ClientUiLibraries(BiConsumer<String, Throwable> failure) {
        this(failure, id -> {
            ModContainer mod = Loader.instance().getIndexedModList().get(id);
            return mod == null ? null : mod.getVersion();
        });
    }

    ClientUiLibraries(BiConsumer<String, Throwable> failure, Function<String, String> version) {
        this(failure, version, null);
    }

    ClientUiLibraries(BiConsumer<String, Throwable> failure, Function<String, String> version, ViewerSource viewer) {
        this.viewer = viewer;
        this.failure = Objects.requireNonNull(failure);
        this.version = Objects.requireNonNull(version);
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("Client UI requires the screen thread");
    }

    public boolean drawItem(ItemKey item, int x, int y, int size) {
        requireOwner();
        if (size <= 0 || item.equivalenceNbt().isPresent() || item.meta() >= Short.MAX_VALUE) return false;
        try {
            if (!viewerIconsChecked) {
                viewerIconsChecked = true;
                viewerIcons = "2.8.176-GTNH".equals(version.apply("NotEnoughItems"));
            }
            if (viewerIcons && ViewerItems.icon(item, x, y, size)) return true;
        } catch (RuntimeException | LinkageError error) {
            viewerIcons = false;
            failure.accept("UI_STACK_ICON_UNAVAILABLE", error);
        }
        if (iconsDisabled) return false;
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
        if (!available(source)) return 0;
        try {
            return viewer.size(source);
        } catch (RuntimeException | LinkageError error) {
            disableSide(source, error);
            return 0;
        }
    }

    @Override
    public void endFrame() {
        requireOwner();
        if (viewer != null) viewer.endFrame();
    }

    @Override
    public Optional<ItemKey> read(Source source, int index) {
        return lookup(source, index, false, 0, 0, null);
    }

    @Override
    public Optional<ItemKey> draw(Source source, int index, int x, int y, ItemKey previous) {
        return lookup(source, index, true, x, y, previous);
    }

    private Optional<ItemKey> lookup(Source source, int index, boolean paint, int x, int y, ItemKey previous) {
        requireOwner();
        if (!available(source)) return Optional.empty();
        try {
            return paint ? viewer.draw(source, index, x, y, previous) : viewer.read(source, index);
        } catch (RuntimeException | LinkageError error) {
            disableSide(source, error);
            return Optional.empty();
        }
    }

    private boolean available(Source side) {
        if (dragDisabled || failed.contains(side)) return false;
        if (viewer != null) return true;
        try {
            check("NotEnoughItems", "2.8.176-GTNH");
            viewer = new ViewerItems();
            return true;
        } catch (RuntimeException | LinkageError error) {
            dragDisabled = true;
            failure.accept("UI_VIEWER_DRAG_UNAVAILABLE", error);
            return false;
        }
    }

    private void disableSide(Source side, Throwable error) {
        failed.add(side);
        failure.accept("UI_VIEWER_" + side.name() + "_UNAVAILABLE", error);
    }

    private void check(String id, String expected) {
        if (!expected.equals(version.apply(id))) throw new IllegalStateException("Missing or unsupported " + id);
    }
}
