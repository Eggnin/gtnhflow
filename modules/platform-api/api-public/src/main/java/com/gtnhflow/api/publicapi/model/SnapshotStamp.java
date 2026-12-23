package com.gtnhflow.api.publicapi.model;

import java.util.Objects;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;

/**
 * Provenance and freshness metadata attached to every perception snapshot.
 *
 * <p>Cache reads MUST NOT refresh {@link #capturedAtMonotonicNanos()}; consumers compute
 * {@link #freshnessMs(long)} against the current monotonic clock (specs/platform-perception.md §1).
 */
public final class SnapshotStamp {

    private final SessionId sessionId;
    private final DimensionId dimensionId;
    private final TelemetrySource telemetrySource;
    private final long capturedAtMonotonicNanos;
    private final long clientTick;
    private final long version;

    public SnapshotStamp(
        SessionId sessionId,
        DimensionId dimensionId,
        TelemetrySource telemetrySource,
        long capturedAtMonotonicNanos,
        long clientTick,
        long version) {
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.dimensionId = Objects.requireNonNull(dimensionId, "dimensionId");
        this.telemetrySource = Objects.requireNonNull(telemetrySource, "telemetrySource");
        this.capturedAtMonotonicNanos = capturedAtMonotonicNanos;
        if (clientTick < 0L) {
            throw new IllegalArgumentException("clientTick must be >= 0, got " + clientTick);
        }
        if (version < 0L) {
            throw new IllegalArgumentException("version must be >= 0, got " + version);
        }
        this.clientTick = clientTick;
        this.version = version;
    }

    public SessionId sessionId() {
        return sessionId;
    }

    public DimensionId dimensionId() {
        return dimensionId;
    }

    public TelemetrySource telemetrySource() {
        return telemetrySource;
    }

    public long capturedAtMonotonicNanos() {
        return capturedAtMonotonicNanos;
    }

    public long clientTick() {
        return clientTick;
    }

    public long version() {
        return version;
    }

    public long freshnessMs(long nowMonotonicNanos) {
        long elapsedNanos = nowMonotonicNanos - capturedAtMonotonicNanos;
        if (elapsedNanos <= 0L) {
            return 0L;
        }
        return elapsedNanos / 1_000_000L;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SnapshotStamp)) {
            return false;
        }
        SnapshotStamp other = (SnapshotStamp) o;
        return capturedAtMonotonicNanos == other.capturedAtMonotonicNanos
            && clientTick == other.clientTick
            && version == other.version
            && sessionId.equals(other.sessionId)
            && dimensionId.equals(other.dimensionId)
            && telemetrySource == other.telemetrySource;
    }

    @Override
    public int hashCode() {
        return Objects.hash(sessionId, dimensionId, telemetrySource, capturedAtMonotonicNanos, clientTick, version);
    }

    @Override
    public String toString() {
        return "SnapshotStamp{source=" + telemetrySource
            + ", session=" + sessionId
            + ", dim=" + dimensionId
            + ", tick=" + clientTick
            + ", ver=" + version
            + "}";
    }
}
