package com.gtnhflow.platform.ui;

import com.gtnhflow.platform.ui.adapter.WidgetLayout.Split;

/** All measurements are scaled game pixels. Drawing and pointer input share these rectangles. */
final class PanelLayout {
    static final int TRACK = 6;
    final PanelRect frame, page;
    final PanelRect left, middle, right, bottom, leftEdge, rightEdge, lowerEdge, westEdge, eastEdge;
    final boolean compact;
    private final int minFrame;

    PanelLayout(int width, int height, PanelPreferences prefs) {
        this(width, height, prefs, false);
    }

    PanelLayout(int width, int height, PanelPreferences prefs, boolean viewer) {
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
        page = frame.pad(Math.max(gap, TRACK), gap);
        compact = page.w < 383;
        // Minimum sizes are in scaled pixels. The rail and lower pane take priority in compact windows.
        int minRight = compact ? 94 : 108;
        int minMiddle = compact ? 145 : 153;
        PanelRect remaining = page;
        PanelRect navigationArea = page.left(0);
        if (compact) {
            leftEdge = page.left(0);
        } else {
            Split navigation = new Split(page, false, TRACK, page.w * prefs.left / 100, 84, 276);
            navigationArea = navigation.first;
            leftEdge = navigation.divider;
            remaining = navigation.second;
        }
        Split details = new Split(remaining, false, TRACK, remaining.w - TRACK - page.w * prefs.right / 100,
            Math.min(minMiddle, Math.max(0, remaining.w - TRACK - minRight)), minRight);
        middle = details.first;
        rightEdge = details.divider;
        right = details.second;
        Split lower = new Split(navigationArea, true, TRACK,
            page.h - TRACK - page.h * prefs.lower / 100, Math.min(77, Math.max(0, page.h - TRACK - 48)), 48);
        left = lower.first;
        lowerEdge = lower.divider;
        bottom = lower.second;
        westEdge = frame.left(TRACK).center(TRACK, Math.min(frame.h, 36));
        eastEdge = frame.right(TRACK).center(TRACK, Math.min(frame.h, 36));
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
        if (width <= 0 || page.empty()) return 0;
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
