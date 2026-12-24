package com.gtnhflow.platform.perception;

/**
 * Immutable configuration tuning active WAILA probe rate/distance/timeout limits, session discard
 * window, and sparse topology soft-budget safeguards (specs/platform-perception.md §2-§3).
 */
public final class PerceptionConfig {

    public static final long DEFAULT_GLOBAL_PROBE_COOLDOWN_MS = 250L;
    public static final long DEFAULT_TARGET_PROBE_COOLDOWN_MS = 1_000L;
    public static final double DEFAULT_PROBE_MAX_DISTANCE_BLOCKS = 32.0D;
    public static final long DEFAULT_PROBE_TIMEOUT_MS = 2_500L;
    public static final long DEFAULT_SESSION_DISCARD_WINDOW_MS = 750L;
    public static final int DEFAULT_MAX_PROBES_PER_WINDOW = 10;
    public static final long DEFAULT_PROBE_RATE_WINDOW_MS = 10_000L;
    public static final int DEFAULT_MAX_TOPOLOGY_RADIUS = 32;
    public static final long DEFAULT_TOPOLOGY_SOFT_BUDGET_NANOS = 5_000_000L;

    private final long globalProbeCooldownMs;
    private final long targetProbeCooldownMs;
    private final double probeMaxDistanceBlocks;
    private final long probeTimeoutMs;
    private final long sessionDiscardWindowMs;
    private final int maxProbesPerWindow;
    private final long probeRateWindowMs;
    private final int maxTopologyRadius;
    private final long topologySoftBudgetNanos;

    private PerceptionConfig(Builder builder) {
        if (builder.globalProbeCooldownMs < 0L) {
            throw new IllegalArgumentException("globalProbeCooldownMs must be >= 0");
        }
        if (builder.targetProbeCooldownMs < 0L) {
            throw new IllegalArgumentException("targetProbeCooldownMs must be >= 0");
        }
        if (builder.probeMaxDistanceBlocks <= 0.0D || !Double.isFinite(builder.probeMaxDistanceBlocks)) {
            throw new IllegalArgumentException("probeMaxDistanceBlocks must be > 0");
        }
        if (builder.probeTimeoutMs <= 0L) {
            throw new IllegalArgumentException("probeTimeoutMs must be > 0");
        }
        if (builder.sessionDiscardWindowMs < 0L) {
            throw new IllegalArgumentException("sessionDiscardWindowMs must be >= 0");
        }
        if (builder.maxProbesPerWindow <= 0) {
            throw new IllegalArgumentException("maxProbesPerWindow must be > 0");
        }
        if (builder.probeRateWindowMs <= 0L) {
            throw new IllegalArgumentException("probeRateWindowMs must be > 0");
        }
        if (builder.maxTopologyRadius < 0 || builder.maxTopologyRadius > 1_048_575) {
            throw new IllegalArgumentException("Topology volume must fit in a long");
        }
        if (builder.topologySoftBudgetNanos <= 0L) {
            throw new IllegalArgumentException("topologySoftBudgetNanos must be > 0");
        }
        long maxMillis = Long.MAX_VALUE / 1_000_000L;
        if (builder.globalProbeCooldownMs > maxMillis || builder.targetProbeCooldownMs > maxMillis
            || builder.probeTimeoutMs > maxMillis || builder.sessionDiscardWindowMs > maxMillis
            || builder.probeRateWindowMs > maxMillis) {
            throw new IllegalArgumentException("Probe interval cannot be represented in nanoseconds");
        }
        this.globalProbeCooldownMs = builder.globalProbeCooldownMs;
        this.targetProbeCooldownMs = builder.targetProbeCooldownMs;
        this.probeMaxDistanceBlocks = builder.probeMaxDistanceBlocks;
        this.probeTimeoutMs = builder.probeTimeoutMs;
        this.sessionDiscardWindowMs = builder.sessionDiscardWindowMs;
        this.maxProbesPerWindow = builder.maxProbesPerWindow;
        this.probeRateWindowMs = builder.probeRateWindowMs;
        this.maxTopologyRadius = builder.maxTopologyRadius;
        this.topologySoftBudgetNanos = builder.topologySoftBudgetNanos;
    }

    public static PerceptionConfig defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public long globalProbeCooldownMs() {
        return globalProbeCooldownMs;
    }

    public long globalProbeCooldownNanos() {
        return globalProbeCooldownMs * 1_000_000L;
    }

    public long targetProbeCooldownMs() {
        return targetProbeCooldownMs;
    }

    public long targetProbeCooldownNanos() {
        return targetProbeCooldownMs * 1_000_000L;
    }

    public double probeMaxDistanceBlocks() {
        return probeMaxDistanceBlocks;
    }

    public long probeTimeoutMs() {
        return probeTimeoutMs;
    }

    public long probeTimeoutNanos() {
        return probeTimeoutMs * 1_000_000L;
    }

    public long sessionDiscardWindowMs() {
        return sessionDiscardWindowMs;
    }

    public long sessionDiscardWindowNanos() {
        return sessionDiscardWindowMs * 1_000_000L;
    }

    public int maxProbesPerWindow() {
        return maxProbesPerWindow;
    }

    public long probeRateWindowMs() {
        return probeRateWindowMs;
    }

    public long probeRateWindowNanos() {
        return probeRateWindowMs * 1_000_000L;
    }

    public int maxTopologyRadius() {
        return maxTopologyRadius;
    }

    public long topologySoftBudgetNanos() {
        return topologySoftBudgetNanos;
    }

    public static final class Builder {

        private long globalProbeCooldownMs = DEFAULT_GLOBAL_PROBE_COOLDOWN_MS;
        private long targetProbeCooldownMs = DEFAULT_TARGET_PROBE_COOLDOWN_MS;
        private double probeMaxDistanceBlocks = DEFAULT_PROBE_MAX_DISTANCE_BLOCKS;
        private long probeTimeoutMs = DEFAULT_PROBE_TIMEOUT_MS;
        private long sessionDiscardWindowMs = DEFAULT_SESSION_DISCARD_WINDOW_MS;
        private int maxProbesPerWindow = DEFAULT_MAX_PROBES_PER_WINDOW;
        private long probeRateWindowMs = DEFAULT_PROBE_RATE_WINDOW_MS;
        private int maxTopologyRadius = DEFAULT_MAX_TOPOLOGY_RADIUS;
        private long topologySoftBudgetNanos = DEFAULT_TOPOLOGY_SOFT_BUDGET_NANOS;

        private Builder() {}

        public Builder globalProbeCooldownMs(long value) {
            this.globalProbeCooldownMs = value;
            return this;
        }

        public Builder targetProbeCooldownMs(long value) {
            this.targetProbeCooldownMs = value;
            return this;
        }

        public Builder probeMaxDistanceBlocks(double value) {
            this.probeMaxDistanceBlocks = value;
            return this;
        }

        public Builder probeTimeoutMs(long value) {
            this.probeTimeoutMs = value;
            return this;
        }

        public Builder sessionDiscardWindowMs(long value) {
            this.sessionDiscardWindowMs = value;
            return this;
        }

        public Builder maxProbesPerWindow(int value) {
            this.maxProbesPerWindow = value;
            return this;
        }

        public Builder probeRateWindowMs(long value) {
            this.probeRateWindowMs = value;
            return this;
        }

        public Builder maxTopologyRadius(int value) {
            this.maxTopologyRadius = value;
            return this;
        }

        public Builder topologySoftBudgetNanos(long value) {
            this.topologySoftBudgetNanos = value;
            return this;
        }

        public PerceptionConfig build() {
            return new PerceptionConfig(this);
        }
    }
}
