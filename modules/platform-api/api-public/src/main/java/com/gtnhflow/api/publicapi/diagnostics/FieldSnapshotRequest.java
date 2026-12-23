package com.gtnhflow.api.publicapi.diagnostics;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;

/**
 * Immutable diagnostic field-capture payload copied on the main thread and serialized/compressed
 * asynchronously off-thread (specs/platform-diagnostics.md §3).
 */
public final class FieldSnapshotRequest {

    private final String snapshotId;
    private final SnapshotStamp stamp;
    private final String triggerReason;
    private final TaskId taskId;
    private final TargetRef targetRef;
    private final long captureDurationNanos;
    private final boolean degradedSampling;
    private final String reusedTopologySnapshotId;
    private final Map<String, String> metadata;
    private final SparseTopologySnapshot topology;

    public FieldSnapshotRequest(
        String snapshotId,
        SnapshotStamp stamp,
        String triggerReason,
        TaskId taskId,
        TargetRef targetRef,
        long captureDurationNanos,
        boolean degradedSampling,
        String reusedTopologySnapshotId,
        Map<String, String> metadata,
        SparseTopologySnapshot topology) {
        this.snapshotId = requireNonBlank(snapshotId, "snapshotId");
        this.stamp = Objects.requireNonNull(stamp, "stamp");
        this.triggerReason = requireNonBlank(triggerReason, "triggerReason");
        this.taskId = taskId;
        this.targetRef = targetRef;
        if (captureDurationNanos < 0L) {
            throw new IllegalArgumentException("captureDurationNanos must be >= 0, got " + captureDurationNanos);
        }
        this.captureDurationNanos = captureDurationNanos;
        this.degradedSampling = degradedSampling;
        this.reusedTopologySnapshotId = reusedTopologySnapshotId;
        this.metadata = copyMetadata(metadata);
        this.topology = topology;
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

    public long captureDurationNanos() {
        return captureDurationNanos;
    }

    public boolean degradedSampling() {
        return degradedSampling;
    }

    public Optional<String> reusedTopologySnapshotId() {
        return Optional.ofNullable(reusedTopologySnapshotId);
    }

    public Map<String, String> metadata() {
        return metadata;
    }

    public Optional<SparseTopologySnapshot> topology() {
        return Optional.ofNullable(topology);
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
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
            && Objects.equals(reusedTopologySnapshotId, other.reusedTopologySnapshotId)
            && metadata.equals(other.metadata)
            && Objects.equals(topology, other.topology);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            snapshotId,
            stamp,
            triggerReason,
            taskId,
            targetRef,
            captureDurationNanos,
            degradedSampling,
            reusedTopologySnapshotId,
            metadata,
            topology);
    }

    @Override
    public String toString() {
        return "FieldSnapshotRequest{id=" + snapshotId
            + ", trigger='" + triggerReason + "'"
            + ", degraded=" + degradedSampling
            + "}";
    }
}
