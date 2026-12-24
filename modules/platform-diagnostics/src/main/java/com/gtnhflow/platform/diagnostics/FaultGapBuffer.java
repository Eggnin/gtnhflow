package com.gtnhflow.platform.diagnostics;

import java.util.ArrayList;
import java.util.List;

/**
 * Bounded missing sequence ranges for one archive. Queue batches transfer ownership to the
 * writer at dequeue. A failed timeline append must leave all pending intervals available to retry.
 */
final class FaultGapBuffer {

    private final int capacity;
    private final List<GapInterval> pending = new ArrayList<GapInterval>();
    private long overflowedMerges;
    private long count;

    FaultGapBuffer(int capacity) {
        this.capacity = capacity;
    }

    void recordRange(long first, long last) {
        count += last - first + 1L;
        appendRange(first, last);
    }

    long count() {
        return count;
    }

    void appendTo(FaultGapBuffer destination, long offset) {
        destination.count += count;
        destination.overflowedMerges += overflowedMerges;
        for (GapInterval range : pending) {
            destination.appendRange(offset + range.start, offset + range.end);
        }
    }

    private void appendRange(long first, long last) {
        if (!pending.isEmpty()) {
            GapInterval tail = pending.get(pending.size() - 1);
            if (first == tail.end + 1L || pending.size() == capacity) {
                if (first != tail.end + 1L) {
                    overflowedMerges++;
                }
                tail.end = last;
                return;
            }
        }
        pending.add(new GapInterval(first, last));
    }

    boolean hasPendingIntervals() {
        return !pending.isEmpty();
    }

    long overflowedMerges() {
        return overflowedMerges;
    }

    String formatIntervals() {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < pending.size(); i++) {
            if (i != 0) {
                out.append(", ");
            }
            GapInterval range = pending.get(i);
            out.append(range.start);
            if (range.end != range.start) {
                out.append("..").append(range.end);
            }
        }
        return out.append(']').toString();
    }

    void acknowledge() {
        pending.clear();
        count = 0L;
        overflowedMerges = 0L;
    }

    private static final class GapInterval {

        private final long start;
        private long end;

        private GapInterval(long start, long end) {
            this.start = start;
            this.end = end;
        }
    }
}
