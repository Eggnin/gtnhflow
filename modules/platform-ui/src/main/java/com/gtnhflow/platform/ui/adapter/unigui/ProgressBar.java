/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * widgets/feedback/ProgressBar.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

public final class ProgressBar {
    private double min;
    private double max = 1.0;
    private double value;

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public ProgressBar range(double min, double max) {
        if (max < min) {
            double swap = min;
            min = max;
            max = swap;
        }
        this.min = min;
        this.max = max;
        value(value);
        return this;
    }

    public ProgressBar value(double value) {
        double normalized = clamp(value, min, max);
        if (this.value == normalized) return this;
        this.value = normalized;
        return this;
    }

    public double progress() {
        double range = max - min;
        return range == 0.0 ? 0.0 : clamp((value - min) / range, 0.0, 1.0);
    }

    public void render(TextWidget.RenderContext draw, RectView bounds, int trackColor, int fillColor) {
        int x = Math.round(bounds.x()), y = Math.round(bounds.y());
        int width = Math.round(bounds.width()), height = Math.round(bounds.height());
        if (width <= 0 || height <= 0) return;
        double fillWidth = Math.max(0.0, Math.min(width, width * progress()));
        draw.fill(x, y, width, height, trackColor);
        if (fillWidth > 0.0) draw.fill(x, y, (int) Math.ceil(fillWidth), height, fillColor);
    }
}
