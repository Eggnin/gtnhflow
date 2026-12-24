package com.gtnhflow.platform.diagnostics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Bounded, thread-safe fault buffer recording dropped or unwritable authoritative session sequence
 * intervals when the diagnostics queue hits high watermark or disk writes fail
 * (specs/platform-diagnostics.md §3.3).
 *
 * <p>Contiguous sequence numbers within the same session are coalesced into intervals
 * {@code [start..end]} so prolonged outages remain strictly bounded in memory without silent
 * dropping or recursive snapshots.
 */
final class FaultGapBuffer {

    private final int maxIntervals;
    private final List<GapInterval> intervals;
    private long totalGappedEvents;
    private long overflowedIntervalMerges;
    private boolean forceNewIntervalOnNextRecord;

    FaultGapBuffer(int maxIntervals) {
        if (maxIntervals < 1) {
            throw new IllegalArgumentException("maxIntervals must be >= 1");
        }
        this.maxIntervals = maxIntervals;
        this.intervals = new ArrayList<GapInterval>();
    }

    /**
     * Prevents gaps from a newly started world session (whose authoritative sequence restarts at 1)
     * from merging into or being shadowed by intervals from an earlier session.
     */
    synchronized void markSessionBoundary() {
        if (!intervals.isEmpty()) {
            forceNewIntervalOnNextRecord = true;
        }
    }

    synchronized void recordGap(long sequenceNumber) {
        totalGappedEvents++;
        if (intervals.isEmpty()) {
            intervals.add(new GapInterval(sequenceNumber, sequenceNumber));
            forceNewIntervalOnNextRecord = false;
            return;
        }
        GapInterval last = intervals.get(intervals.size() - 1);
        if (!forceNewIntervalOnNextRecord) {
            if (sequenceNumber >= last.start && sequenceNumber <= last.end) {
                return;
            }
            if (sequenceNumber == last.end + 1L) {
                intervals.set(intervals.size() - 1, new GapInterval(last.start, sequenceNumber));
                return;
            }
        }
        forceNewIntervalOnNextRecord = false;
        if (intervals.size() < maxIntervals) {
            intervals.add(new GapInterval(sequenceNumber, sequenceNumber));
            return;
        }
        // Buffer full: coalesce into the tail interval envelope so memory stays strictly bounded
        long mergedStart = Math.min(last.start, sequenceNumber);
        long mergedEnd = Math.max(last.end, sequenceNumber);
        intervals.set(intervals.size() - 1, new GapInterval(mergedStart, mergedEnd));
        overflowedIntervalMerges++;
    }

    synchronized long totalGappedEvents() {
        return totalGappedEvents;
    }

    synchronized boolean hasPendingIntervals() {
        return !intervals.isEmpty();
    }

    synchronized List<GapInterval> snapshotIntervals() {
        return Collections.unmodifiableList(new ArrayList<GapInterval>(intervals));
    }

    synchronized DrainResult drainPendingIntervals() {
        List<GapInterval> drained = Collections.unmodifiableList(new ArrayList<GapInterval>(intervals));
        long merges = overflowedIntervalMerges;
        intervals.clear();
        overflowedIntervalMerges = 0L;
        forceNewIntervalOnNextRecord = false;
        return new DrainResult(drained, totalGappedEvents, merges);
    }

    static String formatIntervals(List<GapInterval> list) {
        if (list == null || list.isEmpty()) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(list.get(i).format());
        }
        sb.append(']');
        return sb.toString();
    }

    static final class GapInterval {

        private final long start;
        private final long end;

        GapInterval(long start, long end) {
            this.start = start;
            this.end = end;
        }

        long start() {
            return start;
        }

        long end() {
            return end;
        }

        String format() {
            return start == end ? Long.toString(start) : start + ".." + end;
        }
    }

    static final class DrainResult {

        private final List<GapInterval> intervals;
        private final long cumulativeGappedEvents;
        private final long overflowedMerges;

        DrainResult(List<GapInterval> intervals, long cumulativeGappedEvents, long overflowedMerges) {
            this.intervals = intervals;
            this.cumulativeGappedEvents = cumulativeGappedEvents;
            this.overflowedMerges = overflowedMerges;
        }

        List<GapInterval> intervals() {
            return intervals;
        }

        long cumulativeGappedEvents() {
            return cumulativeGappedEvents;
        }

        long overflowedMerges() {
            return overflowedMerges;
        }
    }
}
