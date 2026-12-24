/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * widgets/containers/SplitPanel.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

/** Two slots and a separator. The host owns pointer capture and renders the children. */
public final class SplitPanel {
    private Orientation orientation = Orientation.HORIZONTAL;
    private float splitRatio = 0.5f;
    private float splitterThickness = 5.0f;
    private float minFirstSize = 32.0f;
    private float minSecondSize = 32.0f;

    private static float sanitizeMin(float value) {
        return Float.isFinite(value) ? Math.max(0.0f, value) : 0.0f;
    }

    private static float clamp01(float value) {
        if (!Float.isFinite(value)) return 0.5f;
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    private static float clamp(float value, float min, float max) {
        if (max < min) return min;
        return Math.max(min, Math.min(max, value));
    }

    public SplitPanel orientation(Orientation orientation) {
        Orientation normalized = orientation == null ? Orientation.HORIZONTAL : orientation;
        if (this.orientation == normalized) return this;
        this.orientation = normalized;
        return this;
    }

    public float splitRatio() {
        return splitRatio;
    }

    public SplitPanel splitRatio(float splitRatio) {
        float normalized = clamp01(splitRatio);
        if (this.splitRatio == normalized) return this;
        this.splitRatio = normalized;
        return this;
    }

    public SplitPanel splitterThickness(float splitterThickness) {
        float normalized = Float.isFinite(splitterThickness) ? Math.max(1.0f, splitterThickness) : 5.0f;
        if (this.splitterThickness == normalized) return this;
        this.splitterThickness = normalized;
        return this;
    }

    public SplitPanel minFirstSize(float minFirstSize) {
        this.minFirstSize = sanitizeMin(minFirstSize);
        return this;
    }

    public SplitPanel minSecondSize(float minSecondSize) {
        this.minSecondSize = sanitizeMin(minSecondSize);
        return this;
    }

    public LayoutRects arrange(RectView bounds) {
        return layoutRects(bounds.x(), bounds.y(), bounds.width(), bounds.height());
    }

    private LayoutRects layoutRects(float x, float y, float width, float height) {
        float available = Math.max(0.0f, (orientation == Orientation.HORIZONTAL ? width : height) - splitterThickness);
        float firstSize = available * splitRatio;
        firstSize = clamp(firstSize, Math.min(minFirstSize, available), Math.max(0.0f, available - minSecondSize));
        float secondSize = Math.max(0.0f, available - firstSize);

        if (orientation == Orientation.HORIZONTAL) {
            return new LayoutRects(
                    new MutableRect(x, y, firstSize, height),
                    new MutableRect(x + firstSize, y, splitterThickness, height),
                    new MutableRect(x + firstSize + splitterThickness, y, secondSize, height));
        }
        return new LayoutRects(
                new MutableRect(x, y, width, firstSize),
                new MutableRect(x, y + firstSize, width, splitterThickness),
                new MutableRect(x, y + firstSize + splitterThickness, width, secondSize));
    }

    public static final class LayoutRects {
        public final RectView first, splitter, second;

        private LayoutRects(RectView first, RectView splitter, RectView second) {
            this.first = first;
            this.splitter = splitter;
            this.second = second;
        }
    }
}
