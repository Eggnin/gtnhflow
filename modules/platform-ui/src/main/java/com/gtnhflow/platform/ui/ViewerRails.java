package com.gtnhflow.platform.ui;

import java.util.Optional;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiItemDrop.Source;
import com.gtnhflow.platform.ui.adapter.ViewerSource;

/** Read-only projection of the two live viewer lists. Per-window paging and pointer capture. */
final class ViewerRails {
    static final int STEP = 18;
    private final Rail left = new Rail(Source.BOOKMARKS), right = new Rail(Source.CATALOG);
    private final ViewerSource source;
    private final PanelRenderer renderer;
    private final UiHost host;
    private PanelFrame drawn;
    private int lastWidth, lastHeight;
    private Capture capture;

    private static final class Capture {
        final PanelFrame origin;
        final Source side;
        final int index;
        final ItemKey key;

        Capture(PanelFrame origin, Source side, int index, ItemKey key) {
            this.origin = origin;
            this.side = side;
            this.index = index;
            this.key = key;
        }
    }

    ViewerRails(ViewerSource source, PanelRenderer renderer, UiHost host) {
        this.source = source;
        this.renderer = renderer;
        this.host = host;
    }

    void resize() {
        capture = null;
        drawn = null;
    }

    void reset() {
        resize();
        left.clear();
        right.clear();
    }

    boolean dragging() { return capture != null; }

    void draw(PanelFrame model, int width, int height, int x, int y) {
        draw(model, width, height, x, y, null);
    }

    void draw(PanelFrame model, int width, int height, int x, int y, PanelCanvas canvas) {
        if (width != lastWidth || height != lastHeight || renderer.drag().active()) {
            resize();
            lastWidth = width;
            lastHeight = height;
        }
        if (renderer.drag().active()) return;
        if (!renderer.acceptsDrops() || model.layout.filled) {
            reset();
            return;
        }
        if (capture != null && !capture.origin.sameDropView(model)) {
            host.cancelDrop("view_changed");
            capture = null;
        }
        PanelRect frame = renderer.drag().layout(model, width, height).frame;
        try {
            paint(model, frame, width, height, x, y, canvas);
        } finally {
            source.endFrame();
        }
    }

    private void paint(PanelFrame model, PanelRect frame, int width, int height, int x, int y, PanelCanvas canvas) {
        PanelWidgets ui = canvas == null ? null
            : new PanelWidgets(canvas, model.theme, java.util.Collections.emptyList(), x, y);
        left.draw(new PanelRect(0, 0, frame.x, height), ui);
        right.draw(new PanelRect(frame.right(), 0, width - frame.right(), height), ui);
        drawn = model;
        if (ui != null && capture == null) {
            Rail side = left.bounds.contains(x, y) ? left : right;
            int cell = side.hit(x, y);
            if (cell >= 0 && side.keys[cell] != null) {
                ItemKey key = side.keys[cell];
                ui.tooltip(canvas.itemLabel(key) + " · " + key + " · 拖入目标");
                DeskPaint.tooltip(ui, width, height, x, y);
            }
        }
        if (capture != null) {
            int px = PanelLayout.clamp(x - 8, 0, width - 16);
            int py = PanelLayout.clamp(y - 8, 0, height - 16);
            Rail rail = capture.side == Source.BOOKMARKS ? left : right;
            if (!rail.matches(capture) || !source.draw(capture.side, capture.index, px, py, capture.key)
                .filter(capture.key::equals).isPresent()) {
                host.cancelDrop("source_changed");
                capture = null;
            }
        }
    }

    boolean press(int x, int y) {
        capture = null;
        if (drawn == null || !drawn.sameDropView(host.model())) return false;
        Rail rail = left.bounds.contains(x, y) ? left : right;
        int cell = rail.hit(x, y);
        if (cell < 0 || rail.keys[cell] == null) return false;
        ItemKey key = rail.keys[cell];
        int index = rail.first + cell;
        if (source.read(rail.side, index).filter(key::equals).isPresent()) {
            capture = new Capture(drawn, rail.side, index, key);
        } else host.cancelDrop("source_changed");
        return true;
    }

    boolean release(int x, int y) {
        Capture active = capture;
        capture = null;
        if (active == null) return false;
        if (drawn == null || !active.origin.sameDropView(drawn) || !drawn.sameDropView(host.model())) {
            host.cancelDrop("view_changed");
            return false;
        }
        Optional<PanelInput.Drop> result = renderer.drop(drawn, x, y,
            () -> source.read(active.side, active.index).filter(active.key::equals));
        if (!result.isPresent()) {
            host.cancelDrop("invalid_drop");
            return false;
        }
        return host.deliverDrop(drawn, result.get(), active.side);
    }

    boolean scroll(int x, int y, boolean previous) {
        if (capture != null) return true;
        if (drawn == null) return false;
        // The entire reserved margin belongs to the source, including grid padding and blank rows.
        if (!left.area.contains(x, y) && !right.area.contains(x, y)) return false;
        Rail rail = left.area.contains(x, y) ? left : right;
        if (rail.total == 0 || !drawn.sameDropView(host.model())) return true;
        rail.page = Math.floorMod(rail.page + (previous ? -1 : 1), 1 + (rail.total - 1) / rail.keys.length);
        // Multiple wheel events may arrive before the next draw. Ignore clicks on the previous page.
        java.util.Arrays.fill(rail.keys, null);
        return true;
    }

    private final class Rail {
        final Source side;
        PanelRect bounds = new PanelRect(0, 0, 0, 0);
        PanelRect area = bounds;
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

        boolean matches(Capture selected) {
            int i = selected.index - first;
            return i >= 0 && i < keys.length && selected.key.equals(keys[i]);
        }

        void draw(PanelRect area, PanelWidgets ui) {
            this.area = area;
            columns = area.w / STEP;
            int rows = area.h / STEP;
            bounds = area.center(columns * STEP, rows * STEP);
            int capacity = columns * rows;
            total = capacity == 0 ? 0 : source.size(side);
            if (total <= 0) {
                clear();
                return;
            }
            if (keys.length != capacity) {
                // Reflow around the first previously visible source item instead of retaining its page number.
                page = first / capacity;
                keys = new ItemKey[capacity];
            }
            page = Math.min(page, (total - 1) / capacity);
            first = page * capacity;
            int limit = Math.min(capacity, total - first);
            if (ui != null) {
                for (int i = 0; i < limit; i++) {
                    PanelRect r = new PanelRect(bounds.x + i % columns * STEP, bounds.y + i / columns * STEP, STEP, STEP);
                    DeskPaint.slot(ui, r);
                    if (ui.over(r)) ui.border(r, "accent");
                }
                ui.canvas.flush();
            }
            for (int i = 0; i < limit; i++) {
                int x = bounds.x + i % columns * STEP + 1;
                int y = bounds.y + i / columns * STEP + 1;
                keys[i] = source.draw(side, first + i, x, y, keys[i]).orElse(null);
            }
            java.util.Arrays.fill(keys, limit, capacity, null);
        }
    }
}
