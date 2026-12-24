package com.gtnhflow.platform.ui;

/** All coordinates and font metrics are in scaled GUI pixels. Text starts at its top left. */
public interface PanelCanvas {
    void fill(int x, int y, int width, int height, int argb);

    void text(String value, int x, int y, int argb);

    int width(String value);

    int lineHeight();
}
