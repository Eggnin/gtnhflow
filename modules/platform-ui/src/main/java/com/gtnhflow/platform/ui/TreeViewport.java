package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gtnhflow.api.publicapi.ui.UiCell;
import com.gtnhflow.api.publicapi.ui.UiLayout;

/** One mounted tree. Page anchors stay stable when the user explores a branch. */
final class TreeViewport {
    private static final int W = 84, H = 24, GAP = 8;
    private final List<UiCell> cells;
    private final int[] parents;
    private final PanelTree.Direction direction;
    private final BitSet branches = new BitSet(), folded = new BitSet();
    private final List<PanelRect> pages = new ArrayList<>();
    private final PanelTree full;
    private final Map<Integer, Long> indicators;
    private final boolean continuous;
    private PanelTree tree;
    private PanelCamera camera;
    private int page = -1, focus = -1;
    private boolean exploring;
    private int[] visible = new int[32];
    private int count;

    TreeViewport(UiLayout layout, int width, int height) {
        this(layout, width, height, null);
    }

    TreeViewport(UiLayout layout, int width, int height, Map<Integer, Long> indicators) {
        this.indicators = indicators;
        continuous = indicators != null;
        cells = layout.cells();
        parents = layout.parents();
        direction = layout.direction() == UiLayout.Direction.DOWN ? PanelTree.Direction.DOWN : PanelTree.Direction.RIGHT;
        for (int p : parents) if (p >= 0) branches.set(p);
        full = tree = measure();
        reflow(width, height);
    }

    void reflow(int width, int height) {
        pages.clear();
        if (continuous) {
            pages.add(new PanelRect(0, 0, full.width, full.height));
            return;
        }
        int strideX = Math.max(1, width - W + 1), strideY = Math.max(1, height - H + 1);
        Set<Long> used = new LinkedHashSet<>();
        for (int i = 0; i < parents.length; i++) {
            PanelRect node = full.box(i);
            int x = node.x / strideX * strideX, y = node.y / strideY * strideY;
            if (used.add(((long) x << 32) | y)) pages.add(new PanelRect(x, y, strideX, strideY));
        }
    }

    private PanelTree measure() {
        if (continuous) return new PanelTree(parents, focus, folded, direction, 78, 30, 7, 20);
        return new PanelTree(parents, focus, folded, direction, W, H, GAP, GAP);
    }

    int pages() { return pages.size(); }
    boolean contains(int x, int y) { return camera != null && camera.window.contains(x, y); }

    void reset() {
        tree = full;
        focus = -1;
        exploring = false;
        folded.clear();
        count = 0;
        PanelRect tile = pages.get(page);
        if (continuous) {
            PanelRect w = camera.window;
            double fit = Math.min((w.w - 6.0) / tree.width, (w.h - 6.0) / tree.height);
            camera = new PanelCamera(w).zoomAt(w.x, w.y, Math.max(0.125, Math.min(1, fit)));
            camera = camera.pan((w.w - tree.width * camera.scale) / 2, (w.h - tree.height * camera.scale) / 2);
            return;
        }
        int dx = Math.max(0, (camera.window.w - tree.width) / 2);
        int dy = Math.max(0, (camera.window.h - tree.height) / 2);
        camera = new PanelCamera(camera.window).pan(dx - tile.x, dy - tile.y);
    }

    void zoom(int x, int y, boolean closer) {
        double next = camera.scale * (closer ? 1.25 : 0.8);
        camera = camera.zoomAt(x, y, next);
        exploring = true;
        constrain();
    }

    int percent() { return (int) Math.round(camera.scale * 100); }

    void zoomCenter(boolean closer) {
        PanelRect r = camera.window;
        zoom(r.x + r.w / 2, r.y + r.h / 2, closer);
    }

    void locate(int index) {
        if (index < 0 || index >= cells.size()) return;
        if (tree.box(index) == null) reset();
        camera = new PanelCamera(camera.window).focus(tree.box(index));
        exploring = true;
    }

    void overview(PanelWidgets ui, PanelRect r) {
        ui.fill(r, "well");
        double ratio = Math.min((r.w - 4.0) / tree.width, (r.h - 4.0) / tree.height);
        int x = r.x + (int) ((r.w - tree.width * ratio) / 2);
        int y = r.y + (int) ((r.h - tree.height * ratio) / 2);
        for (int i = 0; i < cells.size(); i++) {
            PanelRect b = tree.box(i);
            if (b != null) ui.fill(new PanelRect(x + (int) (b.x * ratio), y + (int) (b.y * ratio),
                Math.max(1, (int) (b.w * ratio)), Math.max(1, (int) (b.h * ratio))),
                indicators.containsKey(i) ? "bad" : i == 0 ? "accent" : "dim");
        }
        PanelRect view = camera.window;
        ui.border(new PanelRect(x + (int) (camera.localX(view.x) * ratio), y + (int) (camera.localY(view.y) * ratio),
            Math.max(3, (int) (view.w / camera.scale * ratio)), Math.max(3, (int) (view.h / camera.scale * ratio)))
            .intersect(r), "accent");
    }

    void pan(int dx, int dy) {
        camera = camera.pan(dx, dy);
        exploring = true;
        constrain();
    }

    private void constrain() {
        PanelRect view = camera.window;
        PanelRect area = camera.project(new PanelRect(0, 0, tree.width, tree.height));
        int dx = Math.max(view.x + 8 - area.right(), Math.min(0, view.right() - 8 - area.x));
        int dy = Math.max(view.y + 8 - area.end(), Math.min(0, view.end() - 8 - area.y));
        camera = camera.pan(dx, dy);
    }

    int hit(int x, int y) {
        if (!contains(x, y)) return -1;
        for (int i = count - 1; i >= 0; i--) {
            int index = visible[i];
            if (camera.project(tree.box(index)).contains(x, y)) return index;
        }
        return -1;
    }

    boolean branch(int x, int y, boolean isolate) {
        int index = hit(x, y);
        if (index < 0 || !isolate && !branches.get(index)) return false;
        PanelRect before = camera.project(tree.box(index));
        if (isolate) {
            focus = focus == index ? -1 : index;
            folded.clear();
        } else folded.flip(index);
        tree = focus == -1 && folded.isEmpty() ? full : measure();
        PanelRect after = camera.project(tree.box(index));
        camera = camera.pan(before.x - after.x, before.y - after.y);
        exploring = true;
        count = 0;
        return true;
    }

    void draw(PanelWidgets ui, PanelRect area, int currentPage) {
        if (camera == null || currentPage != page) {
            camera = new PanelCamera(area);
            page = currentPage;
            reset();
        } else if (camera.window.x != area.x || camera.window.y != area.y
            || camera.window.w != area.w || camera.window.h != area.h) {
            camera = camera.reframe(area);
            if (exploring) constrain();
            else reset();
        }
        count = 0;
        tree.draw(ui, camera, new PanelTree.Painter() {
            public void node(PanelWidgets paint, int index, PanelRect bounds) {
                if (!shown(index)) return;
                if (count == visible.length) visible = java.util.Arrays.copyOf(visible, count * 2);
                visible[count++] = index;
                UiCell cell = cells.get(index);
                if (continuous) {
                    TerminalSlot.node(paint, bounds, cell, tree.parent(index) < 0, indicators.containsKey(index),
                        folded.get(index), area.encloses(bounds));
                    return;
                }
                if (bounds.h < 22 || bounds.w < 56 || !area.encloses(bounds)) {
                    // At overview scale or at the edge, never expose an unreadable drop target.
                    paint.box(bounds, folded.get(index) ? "high" : "tile", true);
                    if (paint.over(bounds)) paint.hint = cell.label();
                } else {
                    PluginLayout.cell(paint, bounds, cell);
                    if (folded.get(index)) paint.fill(bounds.right(3), "warn");
                }
            }

            private boolean shown(int i) {
                PanelRect r = tree.box(i);
                return exploring || pages.get(page).contains(r.x, r.y);
            }

            public void edge(PanelWidgets paint, int index, PanelRect parent, PanelRect child) {
                if (!shown(index) || !shown(tree.parent(index))) return;
                String tone = continuous ? indicators.containsKey(index) ? "bad" : "wire" : "accent";
                camera.projection.connect(paint.canvas, area, parent, child, direction == PanelTree.Direction.DOWN,
                    paint.color(tone));
                if (continuous && camera.scale > 0.5) {
                    paint.fill(new PanelRect(child.x + child.w / 2 - 1, child.y - 3, 3, 3), tone);
                }
            }
        });
    }
}
