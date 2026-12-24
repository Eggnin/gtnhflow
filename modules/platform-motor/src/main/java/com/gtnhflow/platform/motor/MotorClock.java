package com.gtnhflow.platform.motor;

/**
 * Clock abstraction for deterministic timing in {@code platform-motor} and headless tests.
 */
public interface MotorClock {

    long monotonicNanos();

    long epochMillis();

    long clientTick();

    static MotorClock system() {
        return new MotorClock() {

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
                return System.nanoTime() / 50_000_000L;
            }
        };
    }
}
