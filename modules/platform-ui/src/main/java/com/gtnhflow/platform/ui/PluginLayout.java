package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.ui.UiCell;
import com.gtnhflow.api.publicapi.ui.UiLayout;

/** Measures a mounted declaration once per layout and viewport. No plugin paint or input callbacks. */
final class PluginLayout {
    private static final int WIDTH = 84, HEIGHT = 24, GAP = 8;
    private UiLayout layout;
    private int width, height, columns, rows;
    private PanelTree tree;
    private final List<PanelRect> tiles = new ArrayList<>();

    int pages(UiLayout next, PanelRect area) {
        if (next == null || next.cells().isEmpty()) {
            layout = null;
            tree = null;
            tiles.clear();
            return 0;
        }
        if (width != area.w || height != area.h || !next.equals(layout)) {
            width = area.w;
            height = area.h;
            layout = next;
            tree = null;
            tiles.clear();
            if (layout.isTree()) measureTree();
            else {
                columns = Math.max(1, Math.min(width / WIDTH, layout.columns()));
                rows = Math.max(1, height / HEIGHT);
            }
        }
        return tree != null ? tiles.size() : 1 + (layout.cells().size() - 1) / (columns * rows);
    }

    private void measureTree() {
        PanelTree.Direction direction = layout.direction() == UiLayout.Direction.DOWN
            ? PanelTree.Direction.DOWN : PanelTree.Direction.RIGHT;
        tree = new PanelTree(layout.parents(), -1, new BitSet(), direction, WIDTH, HEIGHT, GAP, GAP);
        // Overlap adjacent tiles by one node so even a parent centred between columns fits in full.
        int strideX = Math.max(1, width - WIDTH + 1), strideY = Math.max(1, height - HEIGHT + 1);
        Set<Long> used = new LinkedHashSet<>();
        for (int i = 0; i < layout.cells().size(); i++) {
            PanelRect node = tree.box(i);
            int x = node.x / strideX * strideX, y = node.y / strideY * strideY;
            if (used.add(((long) x << 32) | y)) tiles.add(new PanelRect(x, y, strideX, strideY));
        }
    }

    void draw(PanelWidgets ui, PanelRect area, int page) {
        if (tree == null) {
            int first = page * rows * columns;
            for (int i = 0; i < rows * columns && first + i < layout.cells().size(); i++) {
                PanelRect row = area.below(i / columns * HEIGHT).top(HEIGHT - 2);
                cell(ui, row.column(i % columns, columns, 2), layout.cells().get(first + i));
            }
            return;
        }
        PanelRect tile = tiles.get(page);
        boolean down = layout.direction() == UiLayout.Direction.DOWN;
        tree.draw(ui, new PanelCamera(area).pan(-tile.x, -tile.y), new PanelTree.Painter() {
            public void node(PanelWidgets paint, int index, PanelRect bounds) {
                PanelRect local = tree.box(index);
                if (tile.contains(local.x, local.y)) cell(paint, bounds, layout.cells().get(index));
            }

            public void edge(PanelWidgets paint, int index, PanelRect parent, PanelRect child) {
                int px = parent.x + WIDTH / 2, py = parent.y + HEIGHT / 2;
                int cx = child.x + WIDTH / 2, cy = child.y + HEIGHT / 2;
                int x = (px + cx) / 2, y = (py + cy) / 2;
                if (down) {
                    paint.fill(new PanelRect(px, parent.end(), 1, y - parent.end() + 1), "cyan");
                    paint.fill(new PanelRect(Math.min(px, cx), y, Math.abs(px - cx) + 1, 1), "cyan");
                    paint.fill(new PanelRect(cx, y, 1, child.y - y), "cyan");
                } else {
                    paint.fill(new PanelRect(parent.right(), py, x - parent.right() + 1, 1), "cyan");
                    paint.fill(new PanelRect(x, Math.min(py, cy), 1, Math.abs(py - cy) + 1), "cyan");
                    paint.fill(new PanelRect(x, cy, child.x - x, 1), "cyan");
                }
            }
        });
    }

    private static void cell(PanelWidgets ui, PanelRect area, UiCell cell) {
        boolean accepts = cell.dropId().isPresent();
        ui.box(area, accepts && ui.over(area) ? "high" : "tile", true);
        PanelRect text = area.pad(3, 1);
        if (cell.slot().isPresent()) {
            SlotSnapshot slot = cell.slot().get();
            PanelRect icon = text.left(18);
            if (slot.itemKey().isPresent()) ui.item(icon, slot.itemKey().get());
            else if (slot.presence() == SlotPresence.UNKNOWN) ui.center(icon, "?", "dim");
            else if (accepts) ui.center(icon, "+", "accent");
            text = text.after(20);
            if (slot.itemKey().isPresent()) {
                ui.label(text.bottom(10), "×" + slot.count(), "mid");
                text = text.above(10);
            }
        }
        ui.label(text, cell.label(), "ink");
        if (accepts) {
            ui.border(area, "accent");
            ui.itemTarget(area, null, cell.dropId().get());
            if (ui.over(area)) ui.hint = cell.label() + "  ·  拖入物品";
        }
    }
}
