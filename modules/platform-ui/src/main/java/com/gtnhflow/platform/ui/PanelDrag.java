package com.gtnhflow.platform.ui;

/** Drag preview never mutates the model. Commit one audited command on release of the same screen. */
final class PanelDrag {
    private String side;
    private int startX, startY, ratio;
    private ConsoleModel source;
    private ConsoleLayout original;
    private ConsoleLayout cached;
    private PanelPreferences cachedPreferences;
    private int cachedWidth, cachedHeight;
    private boolean cachedViewer;

    boolean active(String edge) { return edge.equals(side); }
    boolean active() { return side != null; }

    void clear() {
        side = null;
        source = null;
        original = null;
    }

    ConsoleLayout layout(ConsoleModel frame, int width, int height) {
        if (source != null && (source.layout != frame.layout || frame.layout.locked || !frame.confirm.isEmpty()
            || source.page != frame.page || source.screenVersion != frame.screenVersion
            || !java.util.Objects.equals(source.session, frame.session)
            || !java.util.Objects.equals(source.dimension, frame.dimension) || !source.theme.equals(frame.theme))) clear();
        PanelPreferences prefs = frame.layout;
        if (active() && ratio > 0) prefs = prefs.resize(side, ratio);
        boolean viewer = frame.acceptsItems();
        if (cached == null || cachedViewer != viewer || cachedWidth != width || cachedHeight != height || cachedPreferences != prefs) {
            cached = new ConsoleLayout(width, height, prefs, viewer);
            cachedViewer = viewer;
            cachedPreferences = prefs;
            cachedWidth = width;
            cachedHeight = height;
        }
        return cached;
    }

    void start(String action, ConsoleModel frame, int x, int y, int width, int height) {
        if (frame.layout.locked || !frame.confirm.isEmpty()) return;
        original = new ConsoleLayout(width, height, frame.layout, frame.acceptsItems());
        side = action.substring(5);
        source = frame;
        startX = x;
        startY = y;
        ratio = 0;
    }

    void move(int x, int y, int width) {
        if (!active()) return;
        PanelRect edge = original.edge(side);
        int dx = x - startX, dy = y - startY;
        if ("lower".equals(side) ? dy == 0 : dx == 0) {
            ratio = 0;
            return;
        }
        int pointer = "west".equals(side) ? original.frame.x
            : "east".equals(side) ? original.frame.right() : edge.x + edge.w / 2;
        ratio = original.ratio(side, pointer + dx, edge.y + edge.h / 2 + dy, width);
    }

    String finish() {
        String action = !active() || ratio == 0 ? null : "split:" + side + ":" + ratio;
        clear();
        return action;
    }
}
