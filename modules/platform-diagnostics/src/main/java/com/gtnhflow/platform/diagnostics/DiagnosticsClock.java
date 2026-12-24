package com.gtnhflow.platform.diagnostics;

/**
 * Injectable time source for deterministic testing of throttling, soft-budget degradation,
 * and archive timestamps without tying tests to wall-clock sleeps.
 */
public interface DiagnosticsClock {

    long epochMillis();

    long monotonicNanos();

    static DiagnosticsClock systemClock() {
        return new DiagnosticsClock() {

            @Override
            public long epochMillis() {
                return System.currentTimeMillis();
            }

            @Override
            public long monotonicNanos() {
                return System.nanoTime();
            }
        };
    }
}
