package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.ui.UiCell;
import com.gtnhflow.api.publicapi.ui.UiLayout;
import com.gtnhflow.api.publicapi.ui.UiWorkspace;
import com.gtnhflow.platform.ui.adapter.WidgetLayout.Pages;

/** Measures a mounted declaration once per layout and viewport. No plugin paint or input callbacks. */
final class PluginLayout {
    private static final int WIDTH = 84, HEIGHT = 24;
    private UiLayout layout;
    private int width, height;
    private Pages grid;
    private TreeViewport tree, visible;
    private ConsoleSlots.Entry owner;
    private UiWorkspace board;
    private boolean filtered;
    private int[] mapping;

    void begin(PanelFrame frame) {
        visible = null;
        ConsoleSlots.Entry next = frame.entry;
        if (next == null || owner == null || !next.sameMount(owner)) {
            tree = null;
            layout = null;
            board = null;
        }
        owner = next;
    }

    TreeViewport visibleTree() { return visible; }

    TreeViewport diagram(PanelWidgets ui, PanelRect area, UiLayout next, UiWorkspace workspace, boolean filter) {
        if (board != workspace || !next.equals(layout) || filter != filtered) {
            board = workspace;
            layout = next;
            filtered = filter;
            int[] parents = next.parents();
            mapping = new int[parents.length];
            java.util.BitSet keep = new java.util.BitSet();
            if (filter) {
                for (int id : workspace.deficits().keySet()) {
                    for (int p = id; p >= 0 && !keep.get(p); p = parents[p]) keep.set(p);
                }
            } else keep.set(0, parents.length);
            java.util.List<UiCell> cells = new java.util.ArrayList<>();
            java.util.Map<Integer, Long> alerts = new java.util.LinkedHashMap<>();
            int[] visibleParents = new int[keep.cardinality()];
            for (int i = keep.nextSetBit(0); i >= 0; i = keep.nextSetBit(i + 1)) {
                int index = cells.size();
                mapping[i] = index;
                cells.add(next.cells().get(i));
                visibleParents[index] = parents[i] == -1 ? -1 : mapping[parents[i]];
                if (workspace.deficits().containsKey(i)) alerts.put(index, workspace.deficits().get(i));
            }
            tree = new TreeViewport(UiLayout.tree(next.direction(), cells, visibleParents), area.w, area.h, alerts);
        }
        visible = tree;
        tree.draw(ui.within(area), area, 0);
        return tree;
    }

    void locate(int node) { if (visible != null) visible.locate(mapping[node]); }

    int pages(UiLayout next, PanelRect area) {
        if (next == null || next.cells().isEmpty()) {
            layout = null;
            tree = null;
            return 0;
        }
        boolean changed = board != null || !next.equals(layout);
        board = null;
        if (changed || width != area.w || height != area.h) {
            width = area.w;
            height = area.h;
            if (next.isTree()) {
                if (changed) tree = new TreeViewport(next, width, height);
                else tree.reflow(width, height);
            } else {
                tree = null;
                grid = new Pages(area, next.cells().size(), next.columns(), WIDTH - 2, HEIGHT, 2);
            }
        }
        layout = next;
        return tree != null ? tree.pages() : grid.count();
    }

    void draw(PanelWidgets ui, PanelRect area, int page) {
        if (tree == null) {
            grid.draw(area, page, (index, bounds) -> cell(ui, bounds, layout.cells().get(index)));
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
        String title = cell.slot().flatMap(SlotSnapshot::itemKey).filter(item -> cell.label().equals(item.toString()))
            .map(ui.canvas::itemLabel).orElse(cell.label());
        ui.label(text, title, "ink");
        if (ui.over(area) && cell.slot().flatMap(SlotSnapshot::itemKey).isPresent()) {
            ui.tooltip(cell.label() + " · " + cell.slot().get().itemKey().get());
        }
        if (accepts) {
            ui.border(area, "accent");
            ui.itemTarget(area, null, cell.dropId().get());
            if (ui.over(area)) ui.tooltip(cell.label() + "  ·  拖入物品");
        }
    }
}
