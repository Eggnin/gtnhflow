package com.gtnhflow.platform.runtime;

/**
 * Immutable runtime timing and budget configuration for {@code platform-runtime}.
 */
public final class RuntimeConfig {

    public static final long DEFAULT_ATOMIC_PERMIT_TTL_NANOS = 500_000_000L;
    public static final int DEFAULT_LEASE_DURATION_TICKS = 20;
    public static final long NANOS_PER_TICK = 50_000_000L;
    public static final long DEFAULT_PROBE_TIMEOUT_NANOS = 3_000_000_000L;
    public static final int DEFAULT_ESTIMATED_EVENTS_PER_ACTION = 4;

    private final long atomicPermitTtlNanos;
    private final int defaultLeaseDurationTicks;
    private final long probeTimeoutNanos;
    private final int estimatedEventsPerAction;

    public RuntimeConfig(
        long atomicPermitTtlNanos,
        int defaultLeaseDurationTicks,
        long probeTimeoutNanos,
        int estimatedEventsPerAction) {
        if (atomicPermitTtlNanos < 1L) {
            throw new IllegalArgumentException("atomicPermitTtlNanos must be >= 1");
        }
        if (defaultLeaseDurationTicks < 1) {
            throw new IllegalArgumentException("defaultLeaseDurationTicks must be >= 1");
        }
        if (probeTimeoutNanos < 1L) {
            throw new IllegalArgumentException("probeTimeoutNanos must be >= 1");
        }
        if (estimatedEventsPerAction < 1) {
            throw new IllegalArgumentException("estimatedEventsPerAction must be >= 1");
        }
        this.atomicPermitTtlNanos = atomicPermitTtlNanos;
        this.defaultLeaseDurationTicks = defaultLeaseDurationTicks;
        this.probeTimeoutNanos = probeTimeoutNanos;
        this.estimatedEventsPerAction = estimatedEventsPerAction;
    }

    public static RuntimeConfig defaults() {
        return new RuntimeConfig(
            DEFAULT_ATOMIC_PERMIT_TTL_NANOS,
            DEFAULT_LEASE_DURATION_TICKS,
            DEFAULT_PROBE_TIMEOUT_NANOS,
            DEFAULT_ESTIMATED_EVENTS_PER_ACTION);
    }

    public long atomicPermitTtlNanos() {
        return atomicPermitTtlNanos;
    }

    public int defaultLeaseDurationTicks() {
        return defaultLeaseDurationTicks;
    }

    public long probeTimeoutNanos() {
        return probeTimeoutNanos;
    }

    public int estimatedEventsPerAction() {
        return estimatedEventsPerAction;
    }
}
