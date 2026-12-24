package com.gtnhflow.platform.ui;

/** Client-local presentation settings. No session or target identity lives here. */
final class PanelPreferences {
    static final PanelPreferences DEFAULT = new PanelPreferences(23, 25, 37, 0, 0, false, false);

    final int left, right, lower, west, east;
    final boolean filled, locked;

    private PanelPreferences(int left, int right, int lower, int west, int east, boolean filled, boolean locked) {
        this.left = left;
        this.right = right;
        this.lower = lower;
        this.west = west;
        this.east = east;
        this.filled = filled;
        this.locked = locked;
    }

    PanelPreferences toggleLock() {
        return new PanelPreferences(left, right, lower, west, east, filled, !locked);
    }

    PanelPreferences toggleFill() {
        return new PanelPreferences(left, right, lower, west, east, !filled, locked);
    }

    PanelPreferences resize(String side, int percent) {
        switch (side) {
            case "left": return new PanelPreferences(percent, right, lower, west, east, filled, locked);
            case "right": return new PanelPreferences(left, percent, lower, west, east, filled, locked);
            case "lower": return new PanelPreferences(left, right, percent, west, east, filled, locked);
            case "west": return new PanelPreferences(left, right, lower, percent, east, false, locked);
            case "east": return new PanelPreferences(left, right, lower, west, percent, false, locked);
            default: throw new IllegalArgumentException("Unknown edge");
        }
    }
}
