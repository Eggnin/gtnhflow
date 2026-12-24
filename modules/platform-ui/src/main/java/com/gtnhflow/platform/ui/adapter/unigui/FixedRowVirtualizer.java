/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * api/virtualization/FixedRowVirtualizer.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

public final class FixedRowVirtualizer {
    private int itemCount;
    private double itemExtent = 18.0;
    private int overscan = 1;
    private double scrollOffset;
    private double viewportExtent;
    private VirtualRange visibleRange = VirtualRange.EMPTY;

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public int itemCount() {
        return itemCount;
    }

    public FixedRowVirtualizer itemCount(int itemCount) {
        int normalized = Math.max(0, itemCount);
        if (this.itemCount == normalized) return this;
        this.itemCount = normalized;
        scrollOffset = clamp(scrollOffset, 0.0, maxScrollOffset());
        updateVisibleRange();
        return this;
    }

    public double itemExtent() {
        return itemExtent;
    }

    public FixedRowVirtualizer itemExtent(double itemExtent) {
        double normalized = Double.isFinite(itemExtent) ? Math.max(1.0, itemExtent) : 18.0;
        if (this.itemExtent == normalized) return this;
        this.itemExtent = normalized;
        scrollOffset = clamp(scrollOffset, 0.0, maxScrollOffset());
        updateVisibleRange();
        return this;
    }

    public int overscan() {
        return overscan;
    }

    public FixedRowVirtualizer overscan(int overscan) {
        int normalized = Math.max(0, overscan);
        if (this.overscan == normalized) return this;
        this.overscan = normalized;
        updateVisibleRange();
        return this;
    }

    public double scrollOffset() {
        return scrollOffset;
    }

    public FixedRowVirtualizer scrollOffset(double scrollOffset) {
        double normalized = clamp(scrollOffset, 0.0, maxScrollOffset());
        if (this.scrollOffset == normalized) return this;
        this.scrollOffset = normalized;
        updateVisibleRange();
        return this;
    }

    public double viewportExtent() {
        return viewportExtent;
    }

    public FixedRowVirtualizer viewportExtent(double viewportExtent) {
        double normalized = Double.isFinite(viewportExtent) ? Math.max(0.0, viewportExtent) : 0.0;
        if (this.viewportExtent == normalized) return this;
        this.viewportExtent = normalized;
        scrollOffset = clamp(scrollOffset, 0.0, maxScrollOffset());
        updateVisibleRange();
        return this;
    }

    public double contentExtent() {
        return itemCount * itemExtent;
    }

    public double maxScrollOffset() {
        return Math.max(0.0, contentExtent() - viewportExtent);
    }

    public VirtualRange visibleRange() {
        return visibleRange;
    }

    public int firstVisibleIndex() {
        return visibleRange.firstIndex();
    }

    public int lastVisibleIndexExclusive() {
        return visibleRange.lastIndexExclusive();
    }

    public int visibleCount() {
        return visibleRange.count();
    }

    public double itemOffset(int index) {
        return index * itemExtent - scrollOffset;
    }

    private void updateVisibleRange() {
        if (itemCount == 0) {
            visibleRange = VirtualRange.EMPTY;
            return;
        }

        int first = clampIndex((int) Math.floor(scrollOffset / itemExtent) - overscan);
        // Preserve the upstream guard row without overflowing on a deep scroll.
        long visibleItems = (long) Math.ceil(viewportExtent / itemExtent) + overscan * 2L + 1;
        int last = (int) Math.min(itemCount, first + visibleItems);
        visibleRange = new VirtualRange(first, last);
    }

    private int clampIndex(int index) {
        return Math.max(0, Math.min(itemCount, index));
    }
}
