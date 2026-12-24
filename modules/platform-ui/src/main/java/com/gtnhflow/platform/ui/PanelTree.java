package com.gtnhflow.platform.ui;

import java.util.Arrays;
import java.util.BitSet;

/**
 * Ordered forest in content coordinates. Parent indices precede children, -1 starts a root.
 * Compile again on data, fold, focus or size changes. Camera movement only changes projection.
 */
final class PanelTree {
    enum Direction { DOWN, RIGHT }

    interface Painter {
        void edge(PanelWidgets ui, int index, PanelRect parent, PanelRect child);
        void node(PanelWidgets ui, int index, PanelRect bounds);
    }

    private final int[] parent;
    private final PanelRect[] boxes;
    final int width, height;

    PanelTree(int[] parents, int focus, BitSet folded, Direction direction,
        int nodeWidth, int nodeHeight, int horizontalGap, int verticalGap) {
        int count = parents.length;
        if (focus < -1 || focus >= count || nodeWidth < 1 || nodeHeight < 1 || direction == null
            || horizontalGap < 0 || verticalGap < 0) throw new IllegalArgumentException("Invalid tree layout");
        parent = parents.clone();
        boxes = new PanelRect[count];
        int[] depth = new int[count], leaves = new int[count], cursor = new int[count];
        Arrays.fill(depth, -1);
        int levels = 0;
        for (int i = 0; i < count; i++) {
            int p = parent[i];
            if (p < -1 || p >= i) throw new IllegalArgumentException("Parent must precede node " + i);
            if (focus == i) parent[i] = -1;
            if (focus == i || (focus < 0 && p < 0)) depth[i] = 0;
            else if (p >= 0 && depth[p] >= 0 && !folded.get(p)) depth[i] = depth[p] + 1;
            levels = Math.max(levels, depth[i] + 1);
        }

        int span = 0;
        for (int i = count - 1; i >= 0; i--) {
            if (depth[i] < 0) continue;
            leaves[i] = Math.max(1, leaves[i]);
            if (parent[i] < 0) span += leaves[i];
            else leaves[parent[i]] += leaves[i];
        }
        boolean down = direction == Direction.DOWN;
        int sx = Math.addExact(nodeWidth, horizontalGap), sy = Math.addExact(nodeHeight, verticalGap);
        width = Math.max(0, Math.multiplyExact(sx, down ? span : levels) - horizontalGap);
        height = Math.max(0, Math.multiplyExact(sy, down ? levels : span) - verticalGap);
        int root = 0;
        for (int i = 0; i < count; i++) {
            if (depth[i] < 0) continue;
            int p = parent[i];
            cursor[i] = p < 0 ? root : cursor[p];
            if (p < 0) root += leaves[i];
            else cursor[p] += leaves[i];
            int stride = down ? sx : sy;
            int across = cursor[i] * stride + (leaves[i] - 1) * stride / 2;
            boxes[i] = new PanelRect(down ? across : depth[i] * sx, down ? depth[i] * sy : across,
                nodeWidth, nodeHeight);
        }
    }

    PanelRect box(int index) { return boxes[index]; }

    void draw(PanelWidgets ui, PanelCamera camera, Painter painter) {
        PanelWidgets child = ui.within(camera.window);
        PanelRect view = camera.window;
        if (view.empty()) return;
        double left = camera.localX(view.x), right = camera.localX(view.right());
        double top = camera.localY(view.y), bottom = camera.localY(view.end());
        // Cull in content space, including lines whose endpoints both lie outside the viewport.
        // This avoids allocating a projected rectangle for every off-screen node on every frame.
        for (int i = 0; i < boxes.length; i++) {
            PanelRect r = boxes[i];
            if (r == null || parent[i] < 0) continue;
            PanelRect p = boxes[parent[i]];
            if (Math.max(p.right(), r.right()) > left && Math.min(p.x, r.x) < right
                && Math.max(p.end(), r.end()) > top && Math.min(p.y, r.y) < bottom) {
                painter.edge(child, i, camera.project(p), camera.project(r));
            }
        }
        for (int i = 0; i < boxes.length; i++) {
            PanelRect r = boxes[i];
            if (r == null || r.x >= right || r.right() <= left || r.y >= bottom || r.end() <= top) continue;
            PanelRect projected = camera.project(r);
            if (!projected.intersect(view).empty()) painter.node(child, i, projected);
        }
        if (!child.hint.isEmpty()) ui.hint = child.hint;
    }
}
