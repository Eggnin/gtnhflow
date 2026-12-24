/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * widgets/display/Label.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

public final class Label extends TextWidget {
    public Label(String text) {
        super(text);
    }

    @Override
    public Label color(int color) {
        super.color(color);
        return this;
    }

    @Override
    public Label textAlignment(Alignment alignment) {
        super.textAlignment(alignment);
        return this;
    }
}
