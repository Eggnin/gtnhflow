/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * widgets/data/VirtualListView.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

/** Fixed list and grid. Stream the realized window into the host instead of retaining game widgets. */
public final class VirtualListView {
    public interface Cell {
        void arrange(int index, int x, int y, int width, int height);
    }

    private final FixedRowVirtualizer virtualizer = new FixedRowVirtualizer().overscan(0);
    private final int itemCount, gridColumns, itemHeight, rowGap, columnGap;

    public VirtualListView(int itemCount, int columns, int itemHeight, int rowGap, int columnGap) {
        this.itemCount = Math.max(0, itemCount);
        this.gridColumns = Math.max(1, columns);
        this.itemHeight = Math.max(1, itemHeight);
        this.rowGap = Math.max(0, rowGap);
        this.columnGap = Math.max(0, columnGap);
        syncVirtualizerConfiguration();
    }

    public static int calculateGridColumns(int width, int gridCellWidth, int gap) {
        return Math.max(1, (int) Math.floor((width + (double) gap) / (gridCellWidth + gap)));
    }

    private void syncVirtualizerConfiguration() {
        virtualizer.itemExtent(itemHeight + rowGap);
        virtualizer.itemCount(itemCount == 0 ? 0 : (itemCount - 1) / gridColumns + 1);
    }

    public int rowCount() {
        return virtualizer.itemCount();
    }

    public VirtualListView scrollTo(double y, int viewportHeight) {
        virtualizer.viewportExtent(viewportHeight);
        virtualizer.scrollOffset(y);
        return this;
    }

    public int firstVisibleIndex() {
        return realizedRange().firstIndex();
    }

    public int lastVisibleIndexExclusive() {
        return realizedRange().lastIndexExclusive();
    }

    public VirtualRange realizedRange() {
        VirtualRange rows = virtualizer.visibleRange();
        if (gridColumns == 1) return rows;
        return new VirtualRange((int) Math.min(itemCount, (long) rows.firstIndex() * gridColumns),
                (int) Math.min(itemCount, (long) rows.lastIndexExclusive() * gridColumns));
    }

    public int realizedCount() {
        return realizedRange().count();
    }

    public void arrangeItems(RectView bounds, Cell cell) {
        VirtualRange range = realizedRange();
        float x = bounds.x();
        float width = bounds.width();
        float gap = columnGap;
        float cellWidth = Math.max(0.0f, (width - Math.max(0, gridColumns - 1) * gap) / gridColumns);
        for (int index = range.firstIndex(); index < range.lastIndexExclusive(); index++) {
            int row = index / gridColumns;
            int column = index % gridColumns;
            int y = Math.round(bounds.y()) + (int) virtualizer.itemOffset(row);
            // A realized overscan row must never publish a target on the following page.
            if (y >= bounds.bottom()) break;
            if (y + itemHeight <= bounds.y()) continue;
            float left = x + column * (cellWidth + gap);
            cell.arrange(index, Math.round(left), y, Math.round(left + cellWidth) - Math.round(left), itemHeight);
        }
    }
}
