package com.gtnhflow.api.publicapi.id;

/**
 * Monotonic request version attached to asynchronous background computations so stale results
 * are discarded upon arrival and never overwrite newer state or UI (ARCHITECTURE_RULES.md §3.2).
 */
public final class AsyncRequestVersion implements Comparable<AsyncRequestVersion> {

    public static final AsyncRequestVersion INITIAL = new AsyncRequestVersion(1L);

    private final long value;

    public AsyncRequestVersion(long value) {
        if (value < 1L) {
            throw new IllegalArgumentException("AsyncRequestVersion must be >= 1, got " + value);
        }
        this.value = value;
    }

    public long value() {
        return value;
    }

    public AsyncRequestVersion next() {
        if (value == Long.MAX_VALUE) {
            throw new IllegalStateException("AsyncRequestVersion overflow");
        }
        return new AsyncRequestVersion(value + 1L);
    }

    public boolean isStaleComparedTo(AsyncRequestVersion latest) {
        return this.value < latest.value;
    }

    @Override
    public int compareTo(AsyncRequestVersion other) {
        return Long.compare(this.value, other.value);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof AsyncRequestVersion)) {
            return false;
        }
        return value == ((AsyncRequestVersion) o).value;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(value);
    }

    @Override
    public String toString() {
        return "req:" + value;
    }
}
