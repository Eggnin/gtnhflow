package com.gtnhflow.platform.ui;

import java.util.Optional;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiItemDrop.Source;
import com.gtnhflow.platform.ui.adapter.ViewerSource;

/** Read-only projection of the two live viewer lists. Per-window paging and pointer capture. */
final class ViewerRails {
    private static final int STEP = 18;
    private final Rail left = new Rail(Source.BOOKMARKS), right = new Rail(Source.CATALOG);
    private final ViewerSource source;
    private final ConsoleRenderer renderer;
    private final FlowConsole console;
    private ConsoleModel drawn;
    private Capture capture;

    private static final class Capture {
        final ConsoleModel origin;
        final Source side;
        final int index;
        final ItemKey key;

        Capture(ConsoleModel origin, Source side, int index, ItemKey key) {
            this.origin = origin;
            this.side = side;
            this.index = index;
            this.key = key;
        }
    }

    ViewerRails(ViewerSource source, ConsoleRenderer renderer, FlowConsole console) {
        this.source = source;
        this.renderer = renderer;
        this.console = console;
    }

    void reset() {
        capture = null;
        drawn = null;
        left.clear();
        right.clear();
    }

    boolean dragging() { return capture != null; }

    void draw(ConsoleModel model, int width, int height, int x, int y) {
        if (!renderer.acceptsDrops() || model.layout.filled) {
            if (drawn != null || capture != null) reset();
            return;
        }
        if (capture != null && !capture.origin.sameDropView(model)) {
            console.cancelDrop("view_changed");
            capture = null;
        }
        PanelRect frame = renderer.drag().layout(model, width, height).frame;
        left.draw(new PanelRect(0, 0, frame.x, height));
        right.draw(new PanelRect(frame.right(), 0, width - frame.right(), height));
        drawn = model;
        if (capture != null) {
            int px = ConsoleLayout.clamp(x - 8, 0, width - 16);
            int py = ConsoleLayout.clamp(y - 8, 0, height - 16);
            Rail rail = capture.side == Source.BOOKMARKS ? left : right;
            if (capture.index >= rail.total || !source.draw(capture.side, capture.index, px, py)
                .filter(capture.key::equals).isPresent()) {
                console.cancelDrop("source_changed");
                capture = null;
            }
        }
    }

    boolean press(int x, int y) {
        capture = null;
        if (drawn == null || !drawn.sameDropView(console.model())) return false;
        Rail rail = left.bounds.contains(x, y) ? left : right;
        int cell = rail.hit(x, y);
        if (cell < 0 || rail.keys[cell] == null) return false;
        ItemKey key = rail.keys[cell];
        int index = rail.first + cell;
        if (source.read(rail.side, index).filter(key::equals).isPresent()) {
            capture = new Capture(drawn, rail.side, index, key);
        } else console.cancelDrop("source_changed");
        return true;
    }

    boolean release(int x, int y) {
        Capture active = capture;
        capture = null;
        if (active == null) return false;
        if (drawn == null || !active.origin.sameDropView(drawn) || !drawn.sameDropView(console.model())) {
            console.cancelDrop("view_changed");
            return false;
        }
        Optional<PanelInput.Drop> result = renderer.drop(drawn, x, y,
            () -> source.read(active.side, active.index).filter(active.key::equals));
        if (!result.isPresent()) {
            console.cancelDrop("invalid_drop");
            return false;
        }
        return console.deliverDrop(drawn, result.get(), active.side);
    }

    boolean scroll(int x, int y, boolean previous) {
        if (drawn == null || !drawn.sameDropView(console.model())) return false;
        if (capture != null) return true;
        Rail rail = left.bounds.contains(x, y) ? left : right;
        if (!rail.bounds.contains(x, y) || rail.total == 0) return false;
        rail.page = Math.floorMod(rail.page + (previous ? -1 : 1), 1 + (rail.total - 1) / rail.keys.length);
        // Multiple wheel events may arrive before the next draw. Ignore clicks on the previous page.
        java.util.Arrays.fill(rail.keys, null);
        return true;
    }

    private final class Rail {
        final Source side;
        PanelRect bounds = new PanelRect(0, 0, 0, 0);
        ItemKey[] keys = new ItemKey[0];
        int page, first, columns, total;

        Rail(Source side) { this.side = side; }

        void clear() {
            page = first = total = 0;
            if (keys.length != 0) keys = new ItemKey[0];
        }

        int hit(int x, int y) {
            if (!bounds.contains(x, y)) return -1;
            int index = (y - bounds.y) / STEP * columns + (x - bounds.x) / STEP;
            return index < keys.length ? index : -1;
        }

        void draw(PanelRect area) {
            columns = area.w / STEP;
            int rows = area.h / STEP;
            bounds = area.center(columns * STEP, rows * STEP);
            int capacity = columns * rows;
            total = capacity == 0 ? 0 : source.size(side);
            if (total <= 0) {
                clear();
                return;
            }
            if (keys.length != capacity) keys = new ItemKey[capacity];
            page = Math.min(page, (total - 1) / capacity);
            first = page * capacity;
            int limit = Math.min(capacity, total - first);
            for (int i = 0; i < limit; i++) {
                int x = bounds.x + i % columns * STEP + 1;
                int y = bounds.y + i / columns * STEP + 1;
                keys[i] = source.draw(side, first + i, x, y).orElse(null);
            }
            java.util.Arrays.fill(keys, limit, capacity, null);
        }
    }
}
