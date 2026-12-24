/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * api/math/RectView.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

public interface RectView {
    float x();

    float y();

    float width();

    float height();

    default float right() {
        return x() + width();
    }

    default float bottom() {
        return y() + height();
    }

    default boolean contains(float px, float py) {
        return px >= x() && py >= y() && px < right() && py < bottom();
    }
}
