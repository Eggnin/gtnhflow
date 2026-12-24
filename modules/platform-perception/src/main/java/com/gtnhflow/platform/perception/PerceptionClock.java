package com.gtnhflow.platform.perception;

/**
 * Clock abstraction for {@code platform-perception} so freshness, probe cooldowns, timeouts, and
 * session discard windows are deterministic and unit-testable without sleeping.
 */
public interface PerceptionClock {

    long monotonicNanos();

    long epochMillis();

    long clientTick();

    static PerceptionClock systemClock(java.util.function.LongSupplier clientTick) {
        java.util.Objects.requireNonNull(clientTick, "clientTick");
        return new PerceptionClock() {

            @Override
            public long monotonicNanos() {
                return System.nanoTime();
            }

            @Override
            public long epochMillis() {
                return System.currentTimeMillis();
            }

            @Override
            public long clientTick() {
                return clientTick.getAsLong();
            }
        };
    }
}
