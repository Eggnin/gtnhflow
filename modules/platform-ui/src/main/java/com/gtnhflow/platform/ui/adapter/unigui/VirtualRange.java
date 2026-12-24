/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * api/virtualization/VirtualRange.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

public final class VirtualRange {
    private final int firstIndex, lastIndexExclusive;
    public static final VirtualRange EMPTY = new VirtualRange(0, 0);

    public VirtualRange(int firstIndex, int lastIndexExclusive) {
        this.firstIndex = Math.max(0, firstIndex);
        this.lastIndexExclusive = Math.max(this.firstIndex, lastIndexExclusive);
    }

    public int firstIndex() { return firstIndex; }
    public int lastIndexExclusive() { return lastIndexExclusive; }

    public int count() {
        return Math.max(0, lastIndexExclusive - firstIndex);
    }

    public boolean contains(int index) {
        return index >= firstIndex && index < lastIndexExclusive;
    }

    public boolean isEmpty() {
        return count() == 0;
    }
}
