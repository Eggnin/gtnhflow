package com.gtnhflow.platform.ui;

/** Immutable content-to-screen transform. The visible rectangle is always in GUI pixels. */
final class PanelCamera {
    final PanelRect window;
    final double scale;
    private final double x, y;

    PanelCamera(PanelRect window) {
        this(window, window.x, window.y, 1);
    }

    private PanelCamera(PanelRect window, double x, double y, double scale) {
        if (!Double.isFinite(scale) || scale <= 0 || !Double.isFinite(x) || !Double.isFinite(y)) {
            throw new IllegalArgumentException("Invalid viewport transform");
        }
        this.window = window;
        this.x = x;
        this.y = y;
        this.scale = scale;
    }

    PanelCamera reframe(PanelRect next) {
        return new PanelCamera(next, x + next.x - window.x + (next.w - window.w) / 2.0,
            y + next.y - window.y + (next.h - window.h) / 2.0, scale);
    }

    PanelCamera pan(double dx, double dy) {
        return new PanelCamera(window, x + dx, y + dy, scale);
    }

    PanelCamera zoomAt(int anchorX, int anchorY, double nextScale) {
        return new PanelCamera(window, anchorX - localX(anchorX) * nextScale,
            anchorY - localY(anchorY) * nextScale, nextScale);
    }

    PanelCamera focus(PanelRect node) {
        return new PanelCamera(window, window.x + window.w / 2.0 - (node.x + node.w / 2.0) * scale,
            window.y + window.h / 2.0 - (node.y + node.h / 2.0) * scale, scale);
    }

    double localX(int px) { return (px - x) / scale; }
    double localY(int py) { return (py - y) / scale; }

    PanelRect project(PanelRect r) {
        int left = pixel(x + scale * r.x), top = pixel(y + scale * r.y);
        return new PanelRect(left, top, pixel(x + scale * r.right()) - left, pixel(y + scale * r.end()) - top);
    }

    private static int pixel(double value) {
        // Leave space for extents and differences even for extreme offscreen coordinates.
        return (int) Math.round(Math.max(-1E9, Math.min(1E9, value)));
    }
}
