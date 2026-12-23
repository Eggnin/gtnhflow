package com.gtnhflow.api.publicapi.diagnostics;

import java.util.Objects;

/**
 * Immutable health report of the black-box diagnostics pipeline, checked by G02 and G07.
 */
public final class DiagnosticsHealthSnapshot {

    private final DiagnosticsHealthState state;
    private final int queuedEvents;
    private final int queueCapacity;
    private final long gappedEventsCount;
    private final String lastErrorSummary;

    public DiagnosticsHealthSnapshot(
        DiagnosticsHealthState state,
        int queuedEvents,
        int queueCapacity,
        long gappedEventsCount,
        String lastErrorSummary) {
        this.state = Objects.requireNonNull(state, "state");
        if (queuedEvents < 0 || queueCapacity < 0 || gappedEventsCount < 0L) {
            throw new IllegalArgumentException("Diagnostics health counters must be >= 0");
        }
        this.queuedEvents = queuedEvents;
        this.queueCapacity = queueCapacity;
        this.gappedEventsCount = gappedEventsCount;
        this.lastErrorSummary = lastErrorSummary == null ? "" : lastErrorSummary;
    }

    public DiagnosticsHealthState state() {
        return state;
    }

    public int queuedEvents() {
        return queuedEvents;
    }

    public int queueCapacity() {
        return queueCapacity;
    }

    public long gappedEventsCount() {
        return gappedEventsCount;
    }

    public String lastErrorSummary() {
        return lastErrorSummary;
    }

    public boolean canAcceptNewActions() {
        return state == DiagnosticsHealthState.HEALTHY;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DiagnosticsHealthSnapshot)) {
            return false;
        }
        DiagnosticsHealthSnapshot other = (DiagnosticsHealthSnapshot) o;
        return queuedEvents == other.queuedEvents
            && queueCapacity == other.queueCapacity
            && gappedEventsCount == other.gappedEventsCount
            && state == other.state
            && lastErrorSummary.equals(other.lastErrorSummary);
    }

    @Override
    public int hashCode() {
        return Objects.hash(state, queuedEvents, queueCapacity, gappedEventsCount, lastErrorSummary);
    }

    @Override
    public String toString() {
        return "DiagnosticsHealthSnapshot{state=" + state
            + ", queued=" + queuedEvents + "/" + queueCapacity
            + ", gapped=" + gappedEventsCount
            + "}";
    }
}
