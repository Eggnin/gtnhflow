package com.gtnhflow.platform.ui.adapter;

import com.gtnhflow.platform.ui.PanelCanvas;
import com.gtnhflow.platform.ui.PanelRect;
import com.gtnhflow.platform.ui.adapter.unigui.MutableRect;
import com.gtnhflow.platform.ui.adapter.unigui.NodeGraph;

/** Snapshot of a graph transform. Panning and zooming create a new projection, never move published targets. */
public final class GraphProjection {
    private final NodeGraph graph;

    public GraphProjection(double x, double y, double scale) {
        graph = new NodeGraph(x, y, scale);
    }

    private GraphProjection copy() {
        return new GraphProjection(graph.viewportX(), graph.viewportY(), graph.zoom());
    }

    public GraphProjection pan(double dx, double dy) {
        GraphProjection next = copy();
        next.graph.panBy(dx, dy);
        return next;
    }

    public GraphProjection zoomAt(int x, int y, double scale) {
        GraphProjection next = copy();
        next.graph.zoomTo(x, y, scale);
        return next;
    }

    public double scale() { return graph.zoom(); }
    public double localX(int x) { return graph.rootToWorldX(x); }
    public double localY(int y) { return graph.rootToWorldY(y); }
    public double screenX(int x) { return graph.worldToRootX(x); }
    public double screenY(int y) { return graph.worldToRootY(y); }

    public void connect(PanelCanvas canvas, PanelRect clip, PanelRect parent, PanelRect child, boolean down, int color) {
        graph.renderConnection(new MutableRect(parent.x, parent.y, parent.w, parent.h),
            new MutableRect(child.x, child.y, child.w, child.h), down,
            (x0, y0, x1, y1) -> segment(canvas, clip, color, Math.round(x0), Math.round(y0),
                Math.round(x1), Math.round(y1)));
    }

    // Clip the major axis BEFORE stepping. A wire may span millions of pixels with both ports offscreen.
    private static void segment(PanelCanvas canvas, PanelRect clip, int color, int x0, int y0, int x1, int y1) {
        int left = Math.max(clip.x, Math.min(x0, x1)), right = Math.min(clip.x + clip.w - 1, Math.max(x0, x1));
        int top = Math.max(clip.y, Math.min(y0, y1)), bottom = Math.min(clip.y + clip.h - 1, Math.max(y0, y1));
        if (right < left || bottom < top) return;
        if (x0 == x1 || y0 == y1) {
            canvas.fill(left, top, right - left + 1, bottom - top + 1, color);
        } else if (Math.abs(x1 - x0) >= Math.abs(y1 - y0)) {
            double slope = (double) (y1 - y0) / (x1 - x0);
            for (int x = left; x <= right; x++) {
                int y = (int) Math.round(y0 + (x - x0) * slope);
                if (y >= top && y <= bottom) canvas.fill(x, y, 1, 1, color);
            }
        } else {
            double slope = (double) (x1 - x0) / (y1 - y0);
            for (int y = top; y <= bottom; y++) {
                int x = (int) Math.round(x0 + (y - y0) * slope);
                if (x >= left && x <= right) canvas.fill(x, y, 1, 1, color);
            }
        }
    }
}
