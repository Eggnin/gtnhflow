package com.gtnhflow.api.publicapi.diagnostics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;

/**
 * Deeply immutable diagnostic field-capture payload copied on the client main thread and
 * serialized/compressed asynchronously off-thread (specs/platform-diagnostics.md §3).
 */
public final class FieldSnapshotRequest {

    private final String snapshotId;
    private final SnapshotStamp stamp;
    private final String triggerReason;
    private final TaskId taskId;
    private final TargetRef targetRef;
    private final PlayerFieldState playerState;
    private final OpenWindowFieldState openWindowState;
    private final List<TargetTelemetrySnapshot> targetTelemetries;
    private final List<ContainerInventorySnapshot> knownInventories;
    private final SparseTopologySnapshot topology;
    private final String reusedTopologySnapshotId;
    private final long captureDurationNanos;
    private final boolean degradedSampling;
    private final Long deferredSupplementStartNanos;
    private final Long deferredSupplementEndNanos;
    private final Map<String, String> metadata;

    private FieldSnapshotRequest(Builder builder) {
        this.snapshotId = requireNonBlank(builder.snapshotId, "snapshotId");
        this.stamp = Objects.requireNonNull(builder.stamp, "stamp");
        this.triggerReason = requireNonBlank(builder.triggerReason, "triggerReason");
        this.taskId = builder.taskId;
        this.targetRef = builder.targetRef;
        this.playerState = builder.playerState;
        this.openWindowState = builder.openWindowState;
        this.targetTelemetries = copyList(builder.targetTelemetries, "targetTelemetries element");
        this.knownInventories = copyList(builder.knownInventories, "knownInventories element");
        this.topology = builder.topology;
        this.reusedTopologySnapshotId = builder.reusedTopologySnapshotId;
        if (builder.captureDurationNanos < 0L) {
            throw new IllegalArgumentException(
                "captureDurationNanos must be >= 0, got " + builder.captureDurationNanos);
        }
        if (builder.deferredSupplementStartNanos != null
            && builder.deferredSupplementEndNanos != null
            && builder.deferredSupplementEndNanos.longValue() < builder.deferredSupplementStartNanos.longValue()) {
            throw new IllegalArgumentException("deferredSupplementEndNanos cannot precede start");
        }
        this.captureDurationNanos = builder.captureDurationNanos;
        this.degradedSampling = builder.degradedSampling;
        this.deferredSupplementStartNanos = builder.deferredSupplementStartNanos;
        this.deferredSupplementEndNanos = builder.deferredSupplementEndNanos;
        this.metadata = copyMetadata(builder.metadata);
    }

    public static Builder builder(String snapshotId, SnapshotStamp stamp, String triggerReason) {
        return new Builder(snapshotId, stamp, triggerReason);
    }

    public String snapshotId() {
        return snapshotId;
    }

    public SnapshotStamp stamp() {
        return stamp;
    }

    public String triggerReason() {
        return triggerReason;
    }

    public Optional<TaskId> taskId() {
        return Optional.ofNullable(taskId);
    }

    public Optional<TargetRef> targetRef() {
        return Optional.ofNullable(targetRef);
    }

    public Optional<PlayerFieldState> playerState() {
        return Optional.ofNullable(playerState);
    }

    public Optional<OpenWindowFieldState> openWindowState() {
        return Optional.ofNullable(openWindowState);
    }

    public List<TargetTelemetrySnapshot> targetTelemetries() {
        return targetTelemetries;
    }

    public List<ContainerInventorySnapshot> knownInventories() {
        return knownInventories;
    }

    public Optional<SparseTopologySnapshot> topology() {
        return Optional.ofNullable(topology);
    }

    public Optional<String> reusedTopologySnapshotId() {
        return Optional.ofNullable(reusedTopologySnapshotId);
    }

    public long captureDurationNanos() {
        return captureDurationNanos;
    }

    public boolean degradedSampling() {
        return degradedSampling;
    }

    public Optional<Long> deferredSupplementStartNanos() {
        return Optional.ofNullable(deferredSupplementStartNanos);
    }

    public Optional<Long> deferredSupplementEndNanos() {
        return Optional.ofNullable(deferredSupplementEndNanos);
    }

    public Map<String, String> metadata() {
        return metadata;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    private static <T> List<T> copyList(List<T> input, String elementName) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyList();
        }
        List<T> copy = new ArrayList<T>(input.size());
        for (T element : input) {
            copy.add(Objects.requireNonNull(element, elementName));
        }
        return Collections.unmodifiableList(copy);
    }

    private static Map<String, String> copyMetadata(Map<String, String> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> copy = new LinkedHashMap<String, String>(input.size());
        for (Map.Entry<String, String> entry : input.entrySet()) {
            copy.put(
                Objects.requireNonNull(entry.getKey(), "metadata key"),
                Objects.requireNonNull(entry.getValue(), "metadata value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof FieldSnapshotRequest)) {
            return false;
        }
        FieldSnapshotRequest other = (FieldSnapshotRequest) o;
        return captureDurationNanos == other.captureDurationNanos
            && degradedSampling == other.degradedSampling
            && snapshotId.equals(other.snapshotId)
            && stamp.equals(other.stamp)
            && triggerReason.equals(other.triggerReason)
            && Objects.equals(taskId, other.taskId)
            && Objects.equals(targetRef, other.targetRef)
            && Objects.equals(playerState, other.playerState)
            && Objects.equals(openWindowState, other.openWindowState)
            && targetTelemetries.equals(other.targetTelemetries)
            && knownInventories.equals(other.knownInventories)
            && Objects.equals(topology, other.topology)
            && Objects.equals(reusedTopologySnapshotId, other.reusedTopologySnapshotId)
            && Objects.equals(deferredSupplementStartNanos, other.deferredSupplementStartNanos)
            && Objects.equals(deferredSupplementEndNanos, other.deferredSupplementEndNanos)
            && metadata.equals(other.metadata);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            snapshotId,
            stamp,
            triggerReason,
            taskId,
            targetRef,
            playerState,
            openWindowState,
            targetTelemetries,
            knownInventories,
            topology,
            reusedTopologySnapshotId,
            captureDurationNanos,
            degradedSampling,
            deferredSupplementStartNanos,
            deferredSupplementEndNanos,
            metadata);
    }

    @Override
    public String toString() {
        return "FieldSnapshotRequest{id=" + snapshotId
            + ", trigger='" + triggerReason + "'"
            + ", degraded=" + degradedSampling
            + ", telemetries=" + targetTelemetries.size()
            + ", inventories=" + knownInventories.size()
            + "}";
    }

    public static final class Builder {

        private final String snapshotId;
        private final SnapshotStamp stamp;
        private final String triggerReason;
        private TaskId taskId;
        private TargetRef targetRef;
        private PlayerFieldState playerState;
        private OpenWindowFieldState openWindowState;
        private List<TargetTelemetrySnapshot> targetTelemetries = Collections.emptyList();
        private List<ContainerInventorySnapshot> knownInventories = Collections.emptyList();
        private SparseTopologySnapshot topology;
        private String reusedTopologySnapshotId;
        private long captureDurationNanos;
        private boolean degradedSampling;
        private Long deferredSupplementStartNanos;
        private Long deferredSupplementEndNanos;
        private Map<String, String> metadata = Collections.emptyMap();

        private Builder(String snapshotId, SnapshotStamp stamp, String triggerReason) {
            this.snapshotId = snapshotId;
            this.stamp = stamp;
            this.triggerReason = triggerReason;
        }

        public Builder taskId(TaskId taskId) {
            this.taskId = taskId;
            return this;
        }

        public Builder targetRef(TargetRef targetRef) {
            this.targetRef = targetRef;
            return this;
        }

        public Builder playerState(PlayerFieldState playerState) {
            this.playerState = playerState;
            return this;
        }

        public Builder openWindowState(OpenWindowFieldState openWindowState) {
            this.openWindowState = openWindowState;
            return this;
        }

        public Builder targetTelemetries(List<TargetTelemetrySnapshot> targetTelemetries) {
            this.targetTelemetries = targetTelemetries;
            return this;
        }

        public Builder knownInventories(List<ContainerInventorySnapshot> knownInventories) {
            this.knownInventories = knownInventories;
            return this;
        }

        public Builder topology(SparseTopologySnapshot topology) {
            this.topology = topology;
            return this;
        }

        public Builder reusedTopologySnapshotId(String reusedTopologySnapshotId) {
            this.reusedTopologySnapshotId = reusedTopologySnapshotId;
            return this;
        }

        public Builder captureDurationNanos(long captureDurationNanos) {
            this.captureDurationNanos = captureDurationNanos;
            return this;
        }

        public Builder degradedSampling(boolean degradedSampling) {
            this.degradedSampling = degradedSampling;
            return this;
        }

        public Builder deferredSupplementWindow(long startNanos, long endNanos) {
            this.deferredSupplementStartNanos = Long.valueOf(startNanos);
            this.deferredSupplementEndNanos = Long.valueOf(endNanos);
            return this;
        }

        public Builder metadata(Map<String, String> metadata) {
            this.metadata = metadata;
            return this;
        }

        public FieldSnapshotRequest build() {
            return new FieldSnapshotRequest(this);
        }
    }
}
