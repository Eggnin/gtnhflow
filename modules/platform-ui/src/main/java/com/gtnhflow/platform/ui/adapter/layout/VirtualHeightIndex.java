package com.gtnhflow.platform.ui.adapter.layout;

/*
 * SPDX-License-Identifier: LGPL-3.0-only
 * Adapted from Low-Drag-MC / LDLib2, VirtualHeightIndex.java, commit 909b571e31cc.
 * GTNH Flow, 2026-12-24: Java 8, positive integer heights, exact long offsets, no
 * backing arrays for fixed rows and single-pass Fenwick lookup for variable rows.
 * See META-INF/gtnhflow/ui/NOTICE.txt for the source and license.
 */
public final class VirtualHeightIndex {
    private final int itemCount;
    private final int estimatedHeight;
    private final int[] measuredHeights;
    private final long[] deltas;
    private long totalDelta;

    public VirtualHeightIndex(int count, int height, boolean variable) {
        if (count < 0 || height <= 0 || variable && count == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid virtual list dimensions");
        }
        itemCount = count;
        estimatedHeight = height;
        measuredHeights = variable ? new int[count] : null;
        deltas = variable ? new long[count + 1] : null;
    }

    public int count() { return itemCount; }
    public long total() { return (long) itemCount * estimatedHeight + totalDelta; }

    public long offset(int index) {
        if (index < 0 || index > itemCount) throw new IndexOutOfBoundsException();
        long offset = (long) index * estimatedHeight;
        if (deltas != null) {
            for (int i = index; i > 0; i -= i & -i) offset += deltas[i];
        }
        return offset;
    }

    /** Returns the end sentinel for offsets at or beyond the content. */
    public int at(long pixel) {
        if (pixel < 0) return 0;
        if (pixel >= total()) return itemCount;
        if (deltas == null) return (int) (pixel / estimatedHeight);
        int index = 0;
        long delta = 0;
        for (int bit = Integer.highestOneBit(itemCount); bit != 0; bit >>>= 1) {
            int next = index + bit;
            if (next <= itemCount && (long) next * estimatedHeight + delta + deltas[next] <= pixel) {
                delta += deltas[next];
                index = next;
            }
        }
        return index;
    }

    public void measure(int index, int height) {
        if (deltas == null) throw new IllegalStateException("Fixed height list");
        if (height <= 0) throw new IllegalArgumentException("Row height must be positive");
        int old = measuredHeights[index];
        long change = height - (old == 0 ? estimatedHeight : old);
        measuredHeights[index] = height;
        totalDelta += change;
        for (int i = index + 1; i > 0 && i < deltas.length; i += i & -i) deltas[i] += change;
    }
}
