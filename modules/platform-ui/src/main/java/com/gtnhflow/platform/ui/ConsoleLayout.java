package com.gtnhflow.platform.ui;

/** Keep the instrument and safety controls visible even at the largest game GUI scale. */
final class ConsoleLayout {
    final PanelRect frame, header, navigation, page, footer;
    final int gap;
    final boolean compact;

    ConsoleLayout(int width, int height, int spacing) {
        int margin = Math.min(12, Math.min(width, height) / 65);
        PanelRect display = new PanelRect(0, 0, width, height).pad(margin);
        frame = display.center(Math.min(810, display.w), Math.min(510, display.h));
        compact = frame.w < 438;
        gap = Math.max(3, Math.min(frame.h / 64, spacing));
        PanelRect content = frame.pad(gap);
        int bar = Math.min(34, 20 + frame.h / 48);
        header = content.top(bar);
        footer = content.bottom(bar - 2);
        PanelRect middle = content.below(header.h + gap).above(footer.h + gap);
        navigation = middle.left(compact ? 26 : Math.min(94, frame.w / 6));
        page = middle.after(navigation.w + gap);
    }
}
