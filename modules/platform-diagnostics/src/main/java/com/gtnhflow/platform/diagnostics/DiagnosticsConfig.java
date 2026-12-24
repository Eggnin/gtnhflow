package com.gtnhflow.platform.diagnostics;

import java.nio.file.Path;
import java.time.ZoneId;
import java.util.Objects;

/**
 * Immutable configuration for the two-tier asynchronous black-box diagnostics system
 * (specs/platform-diagnostics.md §1, §3).
 */
public final class DiagnosticsConfig {

    public static final int DEFAULT_MAX_COMPLETED_TASK_ARCHIVES = 20;
    public static final long DEFAULT_MAX_TOTAL_ARCHIVE_BYTES = 100L * 1024L * 1024L;
    public static final int DEFAULT_QUEUE_CAPACITY_EVENTS = 4096;
    public static final int DEFAULT_HIGH_WATERMARK_EVENTS = 3072;
    public static final int DEFAULT_LOW_WATERMARK_EVENTS = 2048;
    public static final long DEFAULT_MAX_QUEUED_BYTES = 16L * 1024L * 1024L;
    public static final long DEFAULT_HIGH_WATERMARK_BYTES = 12L * 1024L * 1024L;
    public static final int DEFAULT_FAULT_BUFFER_CAPACITY = 256;
    public static final long DEFAULT_TARGET_REJECT_THROTTLE_MS = 5_000L;
    public static final long DEFAULT_SOFT_CAPTURE_BUDGET_NANOS = 5_000_000L;
    public static final int DEFAULT_CAPTURE_RADIUS_BLOCKS = 16;
    public static final long DEFAULT_WRITE_RECOVERY_COOLDOWN_MS = 1_000L;

    private final Path rootDirectory;
    private final ZoneId timestampZone;
    private final int maxCompletedTaskArchives;
    private final long maxTotalArchiveBytes;
    private final int queueCapacityEvents;
    private final int highWatermarkEvents;
    private final int lowWatermarkEvents;
    private final long maxQueuedBytes;
    private final long highWatermarkBytes;
    private final int faultBufferCapacity;
    private final long targetRejectThrottleMs;
    private final long softCaptureBudgetNanos;
    private final int captureRadiusBlocks;
    private final long writeRecoveryCooldownMs;

    private DiagnosticsConfig(Builder builder) {
        this.rootDirectory = Objects.requireNonNull(builder.rootDirectory, "rootDirectory").toAbsolutePath().normalize();
        this.timestampZone = Objects.requireNonNull(builder.timestampZone, "timestampZone");
        if (builder.maxCompletedTaskArchives < 1) {
            throw new IllegalArgumentException("maxCompletedTaskArchives must be >= 1");
        }
        if (builder.maxTotalArchiveBytes < 1024L) {
            throw new IllegalArgumentException("maxTotalArchiveBytes must be >= 1024");
        }
        if (builder.queueCapacityEvents < 4) {
            throw new IllegalArgumentException("queueCapacityEvents must be >= 4");
        }
        if (builder.highWatermarkEvents < 1 || builder.highWatermarkEvents >= builder.queueCapacityEvents) {
            throw new IllegalArgumentException(
                "highWatermarkEvents must be in [1, queueCapacityEvents - 1], got " + builder.highWatermarkEvents);
        }
        if (builder.lowWatermarkEvents < 0 || builder.lowWatermarkEvents > builder.highWatermarkEvents) {
            throw new IllegalArgumentException(
                "lowWatermarkEvents must be in [0, highWatermarkEvents], got " + builder.lowWatermarkEvents);
        }
        if (builder.maxQueuedBytes < 1024L) {
            throw new IllegalArgumentException("maxQueuedBytes must be >= 1024");
        }
        if (builder.highWatermarkBytes < 256L || builder.highWatermarkBytes >= builder.maxQueuedBytes) {
            throw new IllegalArgumentException(
                "highWatermarkBytes must be in [256, maxQueuedBytes - 1], got " + builder.highWatermarkBytes);
        }
        if (builder.faultBufferCapacity < 8) {
            throw new IllegalArgumentException("faultBufferCapacity must be >= 8");
        }
        if (builder.targetRejectThrottleMs < 0L) {
            throw new IllegalArgumentException("targetRejectThrottleMs must be >= 0");
        }
        if (builder.softCaptureBudgetNanos <= 0L) {
            throw new IllegalArgumentException("softCaptureBudgetNanos must be > 0");
        }
        if (builder.captureRadiusBlocks < 1) {
            throw new IllegalArgumentException("captureRadiusBlocks must be >= 1");
        }
        if (builder.writeRecoveryCooldownMs < 0L) {
            throw new IllegalArgumentException("writeRecoveryCooldownMs must be >= 0");
        }
        this.maxCompletedTaskArchives = builder.maxCompletedTaskArchives;
        this.maxTotalArchiveBytes = builder.maxTotalArchiveBytes;
        this.queueCapacityEvents = builder.queueCapacityEvents;
        this.highWatermarkEvents = builder.highWatermarkEvents;
        this.lowWatermarkEvents = builder.lowWatermarkEvents;
        this.maxQueuedBytes = builder.maxQueuedBytes;
        this.highWatermarkBytes = builder.highWatermarkBytes;
        this.faultBufferCapacity = builder.faultBufferCapacity;
        this.targetRejectThrottleMs = builder.targetRejectThrottleMs;
        this.softCaptureBudgetNanos = builder.softCaptureBudgetNanos;
        this.captureRadiusBlocks = builder.captureRadiusBlocks;
        this.writeRecoveryCooldownMs = builder.writeRecoveryCooldownMs;
    }

    public static Builder builder(Path rootDirectory) {
        return new Builder(rootDirectory);
    }

    public static DiagnosticsConfig defaults(Path rootDirectory) {
        return builder(rootDirectory).build();
    }

    public Path rootDirectory() {
        return rootDirectory;
    }

    public ZoneId timestampZone() {
        return timestampZone;
    }

    public int maxCompletedTaskArchives() {
        return maxCompletedTaskArchives;
    }

    public long maxTotalArchiveBytes() {
        return maxTotalArchiveBytes;
    }

    public int queueCapacityEvents() {
        return queueCapacityEvents;
    }

    public int highWatermarkEvents() {
        return highWatermarkEvents;
    }

    public int lowWatermarkEvents() {
        return lowWatermarkEvents;
    }

    public long maxQueuedBytes() {
        return maxQueuedBytes;
    }

    public long highWatermarkBytes() {
        return highWatermarkBytes;
    }

    public int faultBufferCapacity() {
        return faultBufferCapacity;
    }

    public long targetRejectThrottleMs() {
        return targetRejectThrottleMs;
    }

    public long softCaptureBudgetNanos() {
        return softCaptureBudgetNanos;
    }

    public int captureRadiusBlocks() {
        return captureRadiusBlocks;
    }

    public long writeRecoveryCooldownMs() {
        return writeRecoveryCooldownMs;
    }

    public static final class Builder {

        private final Path rootDirectory;
        private ZoneId timestampZone = ZoneId.systemDefault();
        private int maxCompletedTaskArchives = DEFAULT_MAX_COMPLETED_TASK_ARCHIVES;
        private long maxTotalArchiveBytes = DEFAULT_MAX_TOTAL_ARCHIVE_BYTES;
        private int queueCapacityEvents = DEFAULT_QUEUE_CAPACITY_EVENTS;
        private int highWatermarkEvents = DEFAULT_HIGH_WATERMARK_EVENTS;
        private int lowWatermarkEvents = DEFAULT_LOW_WATERMARK_EVENTS;
        private long maxQueuedBytes = DEFAULT_MAX_QUEUED_BYTES;
        private long highWatermarkBytes = DEFAULT_HIGH_WATERMARK_BYTES;
        private int faultBufferCapacity = DEFAULT_FAULT_BUFFER_CAPACITY;
        private long targetRejectThrottleMs = DEFAULT_TARGET_REJECT_THROTTLE_MS;
        private long softCaptureBudgetNanos = DEFAULT_SOFT_CAPTURE_BUDGET_NANOS;
        private int captureRadiusBlocks = DEFAULT_CAPTURE_RADIUS_BLOCKS;
        private long writeRecoveryCooldownMs = DEFAULT_WRITE_RECOVERY_COOLDOWN_MS;

        private Builder(Path rootDirectory) {
            this.rootDirectory = Objects.requireNonNull(rootDirectory, "rootDirectory");
        }

        public Builder timestampZone(ZoneId timestampZone) {
            this.timestampZone = timestampZone;
            return this;
        }

        public Builder maxCompletedTaskArchives(int maxCompletedTaskArchives) {
            this.maxCompletedTaskArchives = maxCompletedTaskArchives;
            return this;
        }

        public Builder maxTotalArchiveBytes(long maxTotalArchiveBytes) {
            this.maxTotalArchiveBytes = maxTotalArchiveBytes;
            return this;
        }

        public Builder queueCapacityEvents(int queueCapacityEvents) {
            this.queueCapacityEvents = queueCapacityEvents;
            return this;
        }

        public Builder highWatermarkEvents(int highWatermarkEvents) {
            this.highWatermarkEvents = highWatermarkEvents;
            return this;
        }

        public Builder lowWatermarkEvents(int lowWatermarkEvents) {
            this.lowWatermarkEvents = lowWatermarkEvents;
            return this;
        }

        public Builder maxQueuedBytes(long maxQueuedBytes) {
            this.maxQueuedBytes = maxQueuedBytes;
            return this;
        }

        public Builder highWatermarkBytes(long highWatermarkBytes) {
            this.highWatermarkBytes = highWatermarkBytes;
            return this;
        }

        public Builder faultBufferCapacity(int faultBufferCapacity) {
            this.faultBufferCapacity = faultBufferCapacity;
            return this;
        }

        public Builder targetRejectThrottleMs(long targetRejectThrottleMs) {
            this.targetRejectThrottleMs = targetRejectThrottleMs;
            return this;
        }

        public Builder softCaptureBudgetNanos(long softCaptureBudgetNanos) {
            this.softCaptureBudgetNanos = softCaptureBudgetNanos;
            return this;
        }

        public Builder captureRadiusBlocks(int captureRadiusBlocks) {
            this.captureRadiusBlocks = captureRadiusBlocks;
            return this;
        }

        public Builder writeRecoveryCooldownMs(long writeRecoveryCooldownMs) {
            this.writeRecoveryCooldownMs = writeRecoveryCooldownMs;
            return this;
        }

        public DiagnosticsConfig build() {
            return new DiagnosticsConfig(this);
        }
    }
}
