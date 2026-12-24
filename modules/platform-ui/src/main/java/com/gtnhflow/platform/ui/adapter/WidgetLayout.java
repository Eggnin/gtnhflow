package com.gtnhflow.platform.ui.adapter;

import java.util.function.BiConsumer;

import com.gtnhflow.platform.ui.PanelRect;
import com.gtnhflow.platform.ui.adapter.unigui.MutableRect;
import com.gtnhflow.platform.ui.adapter.unigui.Orientation;
import com.gtnhflow.platform.ui.adapter.unigui.RectView;
import com.gtnhflow.platform.ui.adapter.unigui.SplitPanel;
import com.gtnhflow.platform.ui.adapter.unigui.VirtualListView;

/** Round shared edges only once. No embedded widget or mutable rectangle leaves this adapter. */
public final class WidgetLayout {
    private WidgetLayout() {}

    static RectView bounds(PanelRect r) {
        return new MutableRect(r.x, r.y, r.w, r.h);
    }

    private static PanelRect pixels(RectView r) {
        int x = Math.round(r.x()), y = Math.round(r.y());
        return new PanelRect(x, y, Math.round(r.right()) - x, Math.round(r.bottom()) - y);
    }

    public static final class Split {
        public final PanelRect first, divider, second;

        public Split(PanelRect area, boolean vertical, int thickness, int preferredFirst, int minFirst, int minSecond) {
            int total = vertical ? area.h : area.w;
            if (total == 0) {
                first = divider = second = area;
                return;
            }
            int track = Math.max(1, Math.min(total, thickness));
            SplitPanel.LayoutRects slots = new SplitPanel()
                .orientation(vertical ? Orientation.VERTICAL : Orientation.HORIZONTAL)
                .splitterThickness(track).splitRatio((float) preferredFirst / Math.max(1, total - track))
                .minFirstSize(minFirst).minSecondSize(minSecond).arrange(bounds(area));
            first = pixels(slots.first);
            divider = pixels(slots.splitter);
            second = pixels(slots.second);
        }
    }

    public static final class Pages {
        private final VirtualListView list;
        private final int rows, step;

        public Pages(PanelRect area, int count, int maxColumns, int minWidth, int step, int gap) {
            int columns = Math.min(maxColumns, VirtualListView.calculateGridColumns(area.w, minWidth, gap));
            list = new VirtualListView(count, columns, step - gap, gap, gap);
            this.step = step;
            rows = Math.max(1, area.h / step);
        }

        public Pages(int count, int rowsPerPage, int step) {
            list = new VirtualListView(count, 1, step, 0, 0);
            this.step = step;
            rows = rowsPerPage;
        }

        public int count() { return list.rowCount() == 0 ? 0 : (list.rowCount() - 1) / rows + 1; }

        public void draw(PanelRect area, int page, BiConsumer<Integer, PanelRect> paint) {
            if (page < 0 || page >= count()) return;
            int start = page * rows;
            // Shrink the last viewport so scroll clamping never brings back cells from a previous page.
            int height = Math.min(area.h, Math.min(rows, list.rowCount() - start) * step);
            list.scrollTo((double) start * step, height);
            list.arrangeItems(new MutableRect(area.x, area.y, area.w, height),
                (index, x, y, w, h) -> paint.accept(index, new PanelRect(x, y, w, h)));
        }
    }
}
