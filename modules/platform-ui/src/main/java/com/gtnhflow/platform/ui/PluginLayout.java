package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.ui.UiCell;
import com.gtnhflow.api.publicapi.ui.UiLayout;

/** Measures a mounted declaration once per layout and viewport. No plugin paint or input callbacks. */
final class PluginLayout {
    private static final int WIDTH = 84, HEIGHT = 24;
    private UiLayout layout;
    private int width, height, columns, rows;
    private TreeViewport tree, visible;
    private ConsoleSlots.Entry owner;

    void begin(ConsoleModel frame) {
        visible = null;
        ConsoleSlots.Entry next = frame.page == ConsoleModel.Page.PLUGINS && frame.index < frame.entries.size()
            ? frame.entries.get(frame.index) : null;
        if (next == null || owner == null || !next.sameMount(owner)) {
            tree = null;
            layout = null;
        }
        owner = next;
    }

    TreeViewport visibleTree() { return visible; }

    int pages(UiLayout next, PanelRect area) {
        if (next == null || next.cells().isEmpty()) {
            layout = null;
            tree = null;
            return 0;
        }
        boolean changed = !next.equals(layout);
        if (changed || width != area.w || height != area.h) {
            width = area.w;
            height = area.h;
            if (next.isTree()) {
                if (changed) tree = new TreeViewport(next, width, height);
                else tree.reflow(width, height);
            } else {
                tree = null;
                columns = Math.max(1, Math.min(width / WIDTH, next.columns()));
                rows = Math.max(1, height / HEIGHT);
            }
        }
        layout = next;
        return tree != null ? tree.pages() : 1 + (layout.cells().size() - 1) / (columns * rows);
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
        visible = tree;
        tree.draw(ui, area, page);
    }

    static void cell(PanelWidgets ui, PanelRect area, UiCell cell) {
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
