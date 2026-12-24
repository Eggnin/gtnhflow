package com.gtnhflow.api.internal.motor;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.FaceObstructionState;

/**
 * Factual status report emitted by {@code platform-motor} for a continuous {@code ControlLease},
 * carrying measured navigation/obstruction facts without making scheduling decisions
 * (specs/platform-motor.md §1, M05).
 */
public final class ControlLeaseReport {

    private final String leaseId;
    private final TaskId taskId;
    private final TaskGeneration generation;
    private final ActionKind actionKind;
    private final ControlLeaseState state;
    private final String reasonCode;
    private final String message;
    private final BlockPos3 startPosition;
    private final BlockPos3 currentPosition;
    private final BlockPos3 closestPosition;
    private final Integer heightDelta;
    private final Map<BlockFace, FaceObstructionState> faceObstructions;
    private final long reportedAtMonotonicNanos;

    public ControlLeaseReport(
        String leaseId,
        TaskId taskId,
        TaskGeneration generation,
        ActionKind actionKind,
        ControlLeaseState state,
        String reasonCode,
        String message,
        BlockPos3 startPosition,
        BlockPos3 currentPosition,
        BlockPos3 closestPosition,
        Integer heightDelta,
        Map<BlockFace, FaceObstructionState> faceObstructions,
        long reportedAtMonotonicNanos) {
        this.leaseId = requireNonBlank(leaseId, "leaseId");
        this.taskId = Objects.requireNonNull(taskId, "taskId");
        this.generation = Objects.requireNonNull(generation, "generation");
        this.actionKind = Objects.requireNonNull(actionKind, "actionKind");
        this.state = Objects.requireNonNull(state, "state");
        this.reasonCode = reasonCode == null ? "" : reasonCode;
        this.message = message == null ? "" : message;
        this.startPosition = startPosition;
        this.currentPosition = currentPosition;
        this.closestPosition = closestPosition;
        this.heightDelta = heightDelta;
        this.faceObstructions = copyFaces(faceObstructions);
        this.reportedAtMonotonicNanos = reportedAtMonotonicNanos;
    }

    public String leaseId() {
        return leaseId;
    }

    public TaskId taskId() {
        return taskId;
    }

    public TaskGeneration generation() {
        return generation;
    }

    public ActionKind actionKind() {
        return actionKind;
    }

    public ControlLeaseState state() {
        return state;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String message() {
        return message;
    }

    public Optional<BlockPos3> startPosition() {
        return Optional.ofNullable(startPosition);
    }

    public Optional<BlockPos3> currentPosition() {
        return Optional.ofNullable(currentPosition);
    }

    public Optional<BlockPos3> closestPosition() {
        return Optional.ofNullable(closestPosition);
    }

    public Optional<Integer> heightDelta() {
        return Optional.ofNullable(heightDelta);
    }

    public Map<BlockFace, FaceObstructionState> faceObstructions() {
        return faceObstructions;
    }

    public long reportedAtMonotonicNanos() {
        return reportedAtMonotonicNanos;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    private static Map<BlockFace, FaceObstructionState> copyFaces(Map<BlockFace, FaceObstructionState> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        EnumMap<BlockFace, FaceObstructionState> copy = new EnumMap<BlockFace, FaceObstructionState>(BlockFace.class);
        for (Map.Entry<BlockFace, FaceObstructionState> entry : input.entrySet()) {
            copy.put(
                Objects.requireNonNull(entry.getKey(), "faceObstructions key"),
                Objects.requireNonNull(entry.getValue(), "faceObstructions value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ControlLeaseReport)) {
            return false;
        }
        ControlLeaseReport other = (ControlLeaseReport) o;
        return reportedAtMonotonicNanos == other.reportedAtMonotonicNanos
            && leaseId.equals(other.leaseId)
            && taskId.equals(other.taskId)
            && generation.equals(other.generation)
            && actionKind == other.actionKind
            && state == other.state
            && reasonCode.equals(other.reasonCode)
            && message.equals(other.message)
            && Objects.equals(startPosition, other.startPosition)
            && Objects.equals(currentPosition, other.currentPosition)
            && Objects.equals(closestPosition, other.closestPosition)
            && Objects.equals(heightDelta, other.heightDelta)
            && faceObstructions.equals(other.faceObstructions);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            leaseId,
            taskId,
            generation,
            actionKind,
            state,
            reasonCode,
            message,
            startPosition,
            currentPosition,
            closestPosition,
            heightDelta,
            faceObstructions,
            reportedAtMonotonicNanos);
    }

    @Override
    public String toString() {
        return "ControlLeaseReport{leaseId=" + leaseId
            + ", state=" + state
            + ", reasonCode='" + reasonCode + "'"
            + "}";
    }
}
