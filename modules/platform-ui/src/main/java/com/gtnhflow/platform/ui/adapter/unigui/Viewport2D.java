/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * api/viewport/Viewport2D.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

public final class Viewport2D {
    private static final double DEFAULT_MIN_ZOOM = 0.125;
    private static final double DEFAULT_MAX_ZOOM = 4.0;

    private double x;
    private double y;
    private double zoom = 1.0;
    private double minZoom = DEFAULT_MIN_ZOOM;
    private double maxZoom = DEFAULT_MAX_ZOOM;

    private static double sanitize(double value) {
        return Double.isFinite(value) ? value : 0.0;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public double x() {
        return x;
    }

    public double y() {
        return y;
    }

    public double zoom() {
        return zoom;
    }

    public Viewport2D zoomRange(double minZoom, double maxZoom) {
        double nextMin = Double.isFinite(minZoom) && minZoom > 0.0 ? minZoom : DEFAULT_MIN_ZOOM;
        double nextMax = Double.isFinite(maxZoom) && maxZoom >= nextMin ? maxZoom : Math.max(nextMin, DEFAULT_MAX_ZOOM);
        this.minZoom = nextMin;
        this.maxZoom = nextMax;
        set(x, y, zoom);
        return this;
    }

    public boolean set(double x, double y, double zoom) {
        double nextX = sanitize(x);
        double nextY = sanitize(y);
        double nextZoom = sanitizeZoom(zoom);
        if (this.x == nextX && this.y == nextY && this.zoom == nextZoom) return false;
        this.x = nextX;
        this.y = nextY;
        this.zoom = nextZoom;
        return true;
    }

    public boolean panBy(double deltaScreenX, double deltaScreenY) {
        return set(x + sanitize(deltaScreenX), y + sanitize(deltaScreenY), zoom);
    }

    public boolean zoomTo(double screenX, double screenY, double nextZoom) {
        double normalizedZoom = sanitizeZoom(nextZoom);
        if (normalizedZoom == zoom) return false;

        double pivotX = sanitize(screenX);
        double pivotY = sanitize(screenY);
        double worldX = screenToWorldX(pivotX);
        double worldY = screenToWorldY(pivotY);

        zoom = normalizedZoom;
        x = sanitize(pivotX - worldX * zoom);
        y = sanitize(pivotY - worldY * zoom);
        return true;
    }

    public double worldToScreenX(double worldX) {
        return x + sanitize(worldX) * zoom;
    }

    public double worldToScreenY(double worldY) {
        return y + sanitize(worldY) * zoom;
    }

    public double screenToWorldX(double screenX) {
        return (sanitize(screenX) - x) / zoom;
    }

    public double screenToWorldY(double screenY) {
        return (sanitize(screenY) - y) / zoom;
    }

    private double sanitizeZoom(double value) {
        double safe = Double.isFinite(value) && value > 0.0 ? value : 1.0;
        return clamp(safe, minZoom, maxZoom);
    }
}
