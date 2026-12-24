package com.gtnhflow.platform.ui;

import com.gtnhflow.platform.ui.adapter.layout.VirtualHeightIndex;

/** One visible interval for measuring, rendering and selecting a large list or row-major grid. */
final class PanelRows {
    private final VirtualHeightIndex heights;
    private final PanelRect window;
    final long scroll;
    final int first, end;

    PanelRows(PanelRect window, VirtualHeightIndex heights, long requested) {
        this.heights = heights;
        this.window = window;
        scroll = Math.max(0, Math.min(requested, heights.total() - window.h));
        first = heights.at(scroll);
        long bottom = scroll + window.h;
        end = window.empty() ? first : bottom >= heights.total() ? heights.count() : heights.at(bottom - 1) + 1;
    }

    static PanelRows centered(PanelRect body, int count, int step, int selected) {
        VirtualHeightIndex rows = new VirtualHeightIndex(count, step, false);
        int capacity = body.h / step;
        PanelRect wholeRows = body.top(capacity * step);
        return new PanelRows(wholeRows, rows, (long) (selected - capacity / 2) * step);
    }

    PanelRect row(int index) {
        if (index < first || index >= end) throw new IndexOutOfBoundsException();
        long top = heights.offset(index);
        return new PanelRect(window.x, window.y + (int) (top - scroll), window.w,
            (int) (heights.offset(index + 1) - top));
    }

    int hit(int x, int y) {
        if (!window.contains(x, y)) return -1;
        int index = heights.at(scroll + y - window.y);
        return index < end ? index : -1;
    }
}
