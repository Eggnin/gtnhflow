package com.gtnhflow.platform.ui;

/** Drag preview never mutates the model. Commit one audited command on release of the same screen. */
final class PanelDrag {
    private String side;
    private int startX, startY, ratio, startWidth, startHeight;
    private PanelPreferences preview;
    private PanelFrame source;
    private PanelLayout original;
    private PanelLayout cached;
    private PanelPreferences cachedPreferences;
    private int cachedWidth, cachedHeight;
    private boolean cachedViewer;

    boolean active(String edge) { return edge.equals(side); }
    boolean active() { return side != null; }

    void clear() {
        side = null;
        source = null;
        original = null;
        preview = null;
    }

    PanelLayout layout(PanelFrame frame, int width, int height) {
        if (source != null && (startWidth != width || startHeight != height
            || source.acceptsItems() != frame.acceptsItems() || source.layout != frame.layout
            || frame.layout.locked || frame.modal || frame.stopped
            || source.generation != frame.generation
            || (source.entry != frame.entry && !source.samePluginView(frame))
            || !java.util.Objects.equals(source.session, frame.session)
            || !java.util.Objects.equals(source.dimension, frame.dimension) || !source.theme.equals(frame.theme))) clear();
        PanelPreferences prefs = preview == null ? frame.layout : preview;
        boolean viewer = frame.acceptsItems();
        if (cached == null || cachedViewer != viewer || cachedWidth != width || cachedHeight != height || cachedPreferences != prefs) {
            cached = new PanelLayout(width, height, prefs, viewer);
            cachedViewer = viewer;
            cachedPreferences = prefs;
            cachedWidth = width;
            cachedHeight = height;
        }
        return cached;
    }

    void start(String action, PanelFrame frame, int x, int y, int width, int height) {
        if (frame.layout.locked || frame.modal || frame.stopped) return;
        clear();
        startWidth = width;
        startHeight = height;
        original = layout(frame, width, height);
        side = action.substring(5);
        source = frame;
        startX = x;
        startY = y;
        ratio = 0;
    }

    void move(int x, int y, int width) {
        if (!active()) return;
        if (width != startWidth) {
            clear();
            return;
        }
        PanelRect edge = original.edge(side);
        int dx = x - startX, dy = y - startY;
        if ("lower".equals(side) ? dy == 0 : dx == 0) {
            ratio = 0;
            preview = null;
            return;
        }
        int pointer = "west".equals(side) ? original.frame.x
            : "east".equals(side) ? original.frame.right() : edge.x + edge.w / 2;
        int next = original.ratio(side, pointer + dx, edge.y + edge.h / 2 + dy, width);
        if (next == ratio) return;
        PanelPreferences candidate = source.layout.resize(side, next);
        PanelLayout moved = new PanelLayout(width, startHeight, candidate, source.acceptsItems());
        PanelRect target = moved.edge(side);
        boolean vertical = "lower".equals(side);
        int shift = vertical ? target.y - edge.y : target.x - edge.x;
        // A rounded percent must not move in the opposite direction or silently change a pinned minimum.
        boolean changed = Integer.signum(shift) == Integer.signum(vertical ? dy : dx);
        ratio = changed ? next : 0;
        preview = changed ? candidate : null;
        if (changed) {
            cached = moved;
            cachedPreferences = candidate;
        }
    }

    String finish() {
        String action = !active() || ratio == 0 ? null : "split:" + side + ":" + ratio;
        clear();
        return action;
    }
}
