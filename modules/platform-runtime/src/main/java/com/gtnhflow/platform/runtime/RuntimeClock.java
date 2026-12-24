package com.gtnhflow.platform.runtime;

/**
 * Monotonic and wall-clock time source for {@code platform-runtime}.
 *
 * <p>Injected to enable deterministic simulation tests without touching game ticks or static globals.
 */
public interface RuntimeClock {

    long monotonicNanos();

    long epochMillis();

    long clientTick();

    static RuntimeClock systemClock() {
        return new SystemRuntimeClock();
    }

    final class SystemRuntimeClock implements RuntimeClock {

        private long tickCounter;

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
            return tickCounter;
        }

        public void advanceTick() {
            tickCounter++;
        }
    }
}
