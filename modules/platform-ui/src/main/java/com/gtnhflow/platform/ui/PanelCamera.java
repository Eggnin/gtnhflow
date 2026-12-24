package com.gtnhflow.platform.ui;

import com.gtnhflow.platform.ui.adapter.GraphProjection;

/** Immutable content-to-screen transform. The visible rectangle is always in GUI pixels. */
final class PanelCamera {
    final PanelRect window;
    final double scale;
    final GraphProjection projection;

    PanelCamera(PanelRect window) {
        this(window, window.x, window.y, 1);
    }

    private PanelCamera(PanelRect window, double x, double y, double scale) {
        if (!Double.isFinite(scale) || scale <= 0 || !Double.isFinite(x) || !Double.isFinite(y)) {
            throw new IllegalArgumentException("Invalid viewport transform");
        }
        this.window = window;
        projection = new GraphProjection(x, y, scale);
        this.scale = projection.scale();
    }

    private PanelCamera(PanelRect window, GraphProjection projection) {
        this.window = window;
        this.projection = projection;
        scale = projection.scale();
    }

    PanelCamera reframe(PanelRect next) {
        return new PanelCamera(next, projection.pan(next.x - window.x + (next.w - window.w) / 2.0,
            next.y - window.y + (next.h - window.h) / 2.0));
    }

    PanelCamera pan(double dx, double dy) {
        return new PanelCamera(window, projection.pan(dx, dy));
    }

    PanelCamera zoomAt(int anchorX, int anchorY, double nextScale) {
        return new PanelCamera(window, projection.zoomAt(anchorX, anchorY, nextScale));
    }

    PanelCamera focus(PanelRect node) {
        return new PanelCamera(window, window.x + window.w / 2.0 - (node.x + node.w / 2.0) * scale,
            window.y + window.h / 2.0 - (node.y + node.h / 2.0) * scale, scale);
    }

    double localX(int px) { return projection.localX(px); }
    double localY(int py) { return projection.localY(py); }

    PanelRect project(PanelRect r) {
        int left = pixel(projection.screenX(r.x)), top = pixel(projection.screenY(r.y));
        return new PanelRect(left, top, pixel(projection.screenX(r.right())) - left, pixel(projection.screenY(r.end())) - top);
    }

    private static int pixel(double value) {
        // Leave space for extents and differences even for extreme offscreen coordinates.
        return (int) Math.round(Math.max(-1E9, Math.min(1E9, value)));
    }
}
