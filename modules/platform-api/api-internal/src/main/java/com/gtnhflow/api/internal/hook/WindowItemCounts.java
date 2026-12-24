package com.gtnhflow.api.internal.hook;

import java.util.Objects;

/**
 * Immutable slot counts in window order, without item identities.
 * A present item can have a measured count of zero, distinct from EMPTY and UNKNOWN.
 */
public final class WindowItemCounts {

    public static final int EMPTY = -1;
    public static final int UNKNOWN = -2;

    private final int[] counts;

    public WindowItemCounts(int[] counts) {
        this.counts = Objects.requireNonNull(counts, "counts").clone();
        for (int count : this.counts) {
            if (count < UNKNOWN) {
                throw new IllegalArgumentException("Invalid slot count: " + count);
            }
        }
    }

    public int size() {
        return counts.length;
    }

    public int countAt(int index) {
        return counts[index];
    }
}
