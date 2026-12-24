package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.List;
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
    private PanelTree tree;
    private PanelCamera camera;
    private int page = -1, focus = -1;
    private boolean exploring;
    private int[] visible = new int[32];
    private int count;

    TreeViewport(UiLayout layout, int width, int height) {
        cells = layout.cells();
        parents = layout.parents();
        direction = layout.direction() == UiLayout.Direction.DOWN ? PanelTree.Direction.DOWN : PanelTree.Direction.RIGHT;
        for (int p : parents) if (p >= 0) branches.set(p);
        full = tree = measure();
        reflow(width, height);
    }

    void reflow(int width, int height) {
        pages.clear();
        int strideX = Math.max(1, width - W + 1), strideY = Math.max(1, height - H + 1);
        Set<Long> used = new LinkedHashSet<>();
        for (int i = 0; i < parents.length; i++) {
            PanelRect node = full.box(i);
            int x = node.x / strideX * strideX, y = node.y / strideY * strideY;
            if (used.add(((long) x << 32) | y)) pages.add(new PanelRect(x, y, strideX, strideY));
        }
    }

    private PanelTree measure() {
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
        camera = new PanelCamera(camera.window).pan(-tile.x, -tile.y);
    }

    void zoom(int x, int y, boolean closer) {
        double next = Math.max(0.125, Math.min(2.5, camera.scale * (closer ? 1.25 : 0.8)));
        camera = camera.zoomAt(x, y, next);
        exploring = true;
        constrain();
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
                int px = parent.x + parent.w / 2, py = parent.y + parent.h / 2;
                int cx = child.x + child.w / 2, cy = child.y + child.h / 2;
                int x = (px + cx) / 2, y = (py + cy) / 2;
                if (direction == PanelTree.Direction.DOWN) {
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
}
