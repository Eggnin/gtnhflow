/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * api/layout/Alignment.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

/**
 * Legacy per-axis area alignment retained for backward compatibility.
 */
public enum Alignment {
    /**
     * Aligns or places the item at the start of the available area.
     */
    START,
    /**
     * Aligns or places the item at the center of the available area.
     */
    CENTER,
    /**
     * Aligns or places the item at the end of the available area.
     */
    END,
    /**
     * Aligns the item along the first-line baseline.
     */
    BASELINE,
    /**
     * Stretches the item to fill all available space along the axis.
     */
    STRETCH
}
