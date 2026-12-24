package com.gtnhflow.platform.ui;

import com.gtnhflow.platform.ui.PanelFlex.Track;

/** All measurements are scaled game pixels. Drawing and pointer input share these rectangles. */
final class ConsoleLayout {
    static final int TRACK = 6;
    final PanelRect frame, shell, navigation, tools, footer, page;
    final PanelRect left, middle, right, bottom, leftEdge, rightEdge, lowerEdge, westEdge, eastEdge;
    final boolean compact;
    final int key;
    private final int minFrame;

    ConsoleLayout(int width, int height, PanelPreferences prefs) {
        this(width, height, prefs, false);
    }

    ConsoleLayout(int width, int height, PanelPreferences prefs, boolean viewer) {
        int inset = prefs.filled ? 0 : Math.min(16, height / 23);
        int gap = height >= 310 ? 5 : 4;
        minFrame = viewer ? 280 : 318;
        int room = Math.max(0, width - minFrame);
        int free = Math.min(room / 2, Math.max(width / 12, (width - 890) / 2));
        int west = margin(width, free, room, prefs.west, prefs.filled);
        int east = margin(width, free, room, prefs.east, prefs.filled);
        if (viewer && room >= ViewerRails.STEP * 2) {
            if (west > 0) west = Math.max(west, ViewerRails.STEP);
            if (east > 0) east = Math.max(east, ViewerRails.STEP);
        }
        frame = new PanelRect(west, inset, width - west - east, height - inset * 2);
        key = clamp(frame.h / 13, 20, 33);
        int wing = key + 5;
        shell = frame.pad(wing, 0);
        navigation = frame.left(wing + 2).top((key + 3) * ConsoleTab.values().length + 5);
        tools = frame.right(wing + 2).top(key * 3 + 14);
        PanelRect inside = shell.pad(gap);
        footer = inside.bottom(clamp(frame.h / 16, 18, 26));
        page = inside.above(footer.h + 2);
        compact = page.w < 383;
        int lw = compact ? 0 : clamp(page.w * prefs.left / 100, 84, page.w - 282);
        int rw = compact ? clamp(page.w * prefs.right / 100, 94, page.w - 151)
            : clamp(page.w * prefs.right / 100, 108, page.w - lw - 165);
        PanelRect[] columns = PanelFlex.columns(page, 0, Track.fixed(lw), Track.fixed(compact ? 0 : TRACK),
            Track.fill(0), Track.fixed(TRACK), Track.fixed(rw));
        leftEdge = columns[1];
        middle = columns[2];
        rightEdge = columns[3];
        right = columns[4];
        int lower = clamp(page.h * prefs.lower / 100, 48, page.h - 83);
        PanelRect[] rows = PanelFlex.rows(columns[0], 0, Track.fill(0), Track.fixed(TRACK), Track.fixed(lower));
        left = rows[0];
        lowerEdge = rows[1];
        bottom = rows[2];
        westEdge = frame.left(wing).below(navigation.h).right(6).center(6, 36);
        eastEdge = frame.right(wing).below(tools.h).left(6).center(6, 36);
    }

    static int clamp(int n, int min, int max) {
        return Math.max(min, Math.min(n, max));
    }

    private static int margin(int width, int fallback, int room, int preference, boolean filled) {
        if (filled) return 0;
        return preference == 0 ? fallback : Math.min(room / 2, width * (preference - 1) / 100);
    }

    PanelRect edge(String side) {
        switch (side) {
            case "left": return leftEdge;
            case "right": return rightEdge;
            case "lower": return lowerEdge;
            case "west": return westEdge;
            case "east": return eastEdge;
            default: throw new IllegalArgumentException("Unknown edge");
        }
    }

    int ratio(String side, int x, int y, int width) {
        if ("west".equals(side) || "east".equals(side)) {
            int margin = "west".equals(side) ? x : width - x;
            return 1 + clamp((int) Math.round(100.0 * margin / width), 0, (width - minFrame) * 50 / width);
        }
        if ("lower".equals(side)) return clamp((page.end() - y - TRACK / 2) * 100 / page.h, 10, 85);
        boolean first = "left".equals(side);
        int other = first ? right.w : left.w;
        int size = first ? x - page.x : page.right() - x;
        return clamp((size - TRACK / 2) * 100 / page.w, 10,
            Math.min(60, (page.w - other - (compact ? 151 : 165)) * 100 / page.w));
    }
}
