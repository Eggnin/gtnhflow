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
    private final boolean down;
    private final int step;
    private final int[] order, levelStart;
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
        down = direction == Direction.DOWN;
        int sx = Math.addExact(nodeWidth, horizontalGap), sy = Math.addExact(nodeHeight, verticalGap);
        step = down ? sy : sx;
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

        // Within a level, children must be ordered by their parent's position, not by input ID.
        // Reuse the now-disposable depth and cursor storage for the adjacency lists.
        int[] firstChild = depth, sibling = cursor;
        Arrays.fill(firstChild, -1);
        for (int i = count - 1; i >= 0; i--) {
            if (boxes[i] == null || parent[i] < 0) continue;
            sibling[i] = firstChild[parent[i]];
            firstChild[parent[i]] = i;
        }
        order = leaves;
        levelStart = new int[levels + 1];
        int size = 0;
        for (int i = 0; i < count; i++) if (boxes[i] != null && parent[i] < 0) order[size++] = i;
        for (int level = 0; level < levels; level++) {
            levelStart[level + 1] = size;
            for (int pos = levelStart[level]; pos < levelStart[level + 1]; pos++) {
                for (int child = firstChild[order[pos]]; child >= 0; child = sibling[child]) order[size++] = child;
            }
        }
    }

    int parent(int index) { return parent[index]; }
    PanelRect box(int index) { return boxes[index]; }

    void draw(PanelWidgets ui, PanelCamera camera, Painter painter) {
        PanelWidgets child = ui.within(camera.window);
        PanelRect view = camera.window;
        if (view.empty()) return;
        double left = camera.localX(view.x), right = camera.localX(view.right());
        double top = camera.localY(view.y), bottom = camera.localY(view.end());
        // An edge may cross a viewport with both endpoints outside. Include the level after the viewport.
        int levels = levelStart.length - 1;
        int start = Math.max(0, (int) Math.floor((down ? top : left) / step));
        int end = Math.min(levels, (int) (Math.ceil((down ? bottom : right) / step) + 1));
        double low = down ? left : top, high = down ? right : bottom;
        for (int pass = 0; pass < 2; pass++) {
            boolean edges = pass == 0;
            for (int level = Math.max(start, edges ? 1 : 0); level < end; level++) {
                int stop = levelStart[level + 1];
                int pos = firstVisible(levelStart[level], stop, low, edges);
                for (; pos < stop; pos++) {
                    int i = order[pos];
                    PanelRect r = boxes[i], p = edges ? boxes[parent[i]] : r;
                    if (Math.min(down ? r.x : r.y, down ? p.x : p.y) >= high) break;
                    if (Math.max(p.right(), r.right()) <= left || Math.min(p.x, r.x) >= right
                        || Math.max(p.end(), r.end()) <= top || Math.min(p.y, r.y) >= bottom) continue;
                    PanelRect projected = camera.project(r);
                    if (edges) painter.edge(child, i, camera.project(p), projected);
                    else if (!projected.intersect(view).empty()) painter.node(child, i, projected);
                }
            }
        }
        if (!child.hint.isEmpty()) ui.hint = child.hint;
    }

    // The ends of node boxes and of parent/child spans are both monotone in breadth-first order.
    private int firstVisible(int lo, int hi, double low, boolean edges) {
        while (lo < hi) {
            int mid = (lo + hi) >>> 1, i = order[mid];
            PanelRect r = boxes[i], p = edges ? boxes[parent[i]] : r;
            if (Math.max(down ? r.right() : r.end(), down ? p.right() : p.end()) <= low) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }
}
