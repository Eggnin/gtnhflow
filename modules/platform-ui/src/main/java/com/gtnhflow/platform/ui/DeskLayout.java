package com.gtnhflow.platform.ui;

import com.gtnhflow.platform.ui.adapter.WidgetLayout.Split;

/** The terminal frame uses scaled GUI pixels. Both skins share these exact interaction bounds. */
final class DeskLayout {
    final PanelRect frame, header, tabs, body, footer, list, detail;
    final PanelRect picker, activity, diagram, inspector;
    final boolean narrow, shortScreen;
    final int gap, control;

    DeskLayout(PanelRect bounds, int tabWidth) {
        frame = bounds;
        narrow = bounds.w < 416;
        shortScreen = bounds.h < 275;
        gap = narrow || shortScreen ? 2 : 4;
        control = shortScreen ? 16 : 18;
        PanelRect area = frame.pad(narrow ? 5 : 7, 5);
        boolean stacked = area.w < tabWidth + 111;
        int bar = control + 2;
        header = area.top(bar).right(stacked ? area.w : 112);
        tabs = stacked ? area.below(bar + gap).top(bar) : area.top(bar).before(header.w + 2);
        footer = area.bottom(control);
        body = area.below((stacked ? 2 : 1) * (bar + gap)).above(footer.h + gap);
        Split split = new Split(body, false, gap, body.w / 2, 98, 145);
        list = split.first;
        detail = split.second;

        int left = PanelLayout.clamp(body.w * 22 / 100, 63, 192);
        int right = PanelLayout.clamp(body.w * 24 / 100, 105, 225);
        PanelRect column = body.left(left);
        activity = column.bottom(Math.max(45, body.h * 36 / 100));
        picker = column.above(activity.h + gap);
        diagram = body.after(left + gap).before(right + gap);
        inspector = body.right(right);
    }

    static PanelRect column(PanelRect row, int i, int count, int gap) {
        int usable = row.w - gap * (count - 1);
        int start = usable * i / count, end = usable * (i + 1) / count;
        return row.after(start + i * gap).left(end - start);
    }
}
