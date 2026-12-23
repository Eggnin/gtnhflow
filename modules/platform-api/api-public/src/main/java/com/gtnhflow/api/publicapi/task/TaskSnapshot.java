package com.gtnhflow.api.publicapi.task;

import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;

/**
 * Immutable snapshot of a task's current lifecycle state for UI and monitoring consumers.
 */
public final class TaskSnapshot {

    private final TaskId taskId;
    private final TaskGeneration generation;
    private final String pluginId;
    private final TaskState state;
    private final String summary;
    private final StepId currentStepId;
    private final String terminalReasonCode;
    private final long updatedAtMonotonicNanos;

    public TaskSnapshot(
        TaskId taskId,
        TaskGeneration generation,
        String pluginId,
        TaskState state,
        String summary,
        StepId currentStepId,
        String terminalReasonCode,
        long updatedAtMonotonicNanos) {
        this.taskId = Objects.requireNonNull(taskId, "taskId");
        this.generation = Objects.requireNonNull(generation, "generation");
        this.pluginId = requireNonBlank(pluginId, "pluginId");
        this.state = Objects.requireNonNull(state, "state");
        this.summary = summary == null ? "" : summary;
        this.currentStepId = currentStepId;
        this.terminalReasonCode = terminalReasonCode;
        this.updatedAtMonotonicNanos = updatedAtMonotonicNanos;
    }

    public TaskId taskId() {
        return taskId;
    }

    public TaskGeneration generation() {
        return generation;
    }

    public String pluginId() {
        return pluginId;
    }

    public TaskState state() {
        return state;
    }

    public String summary() {
        return summary;
    }

    public Optional<StepId> currentStepId() {
        return Optional.ofNullable(currentStepId);
    }

    public Optional<String> terminalReasonCode() {
        return Optional.ofNullable(terminalReasonCode);
    }

    public long updatedAtMonotonicNanos() {
        return updatedAtMonotonicNanos;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof TaskSnapshot)) {
            return false;
        }
        TaskSnapshot other = (TaskSnapshot) o;
        return updatedAtMonotonicNanos == other.updatedAtMonotonicNanos
            && taskId.equals(other.taskId)
            && generation.equals(other.generation)
            && pluginId.equals(other.pluginId)
            && state == other.state
            && summary.equals(other.summary)
            && Objects.equals(currentStepId, other.currentStepId)
            && Objects.equals(terminalReasonCode, other.terminalReasonCode);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            taskId,
            generation,
            pluginId,
            state,
            summary,
            currentStepId,
            terminalReasonCode,
            updatedAtMonotonicNanos);
    }

    @Override
    public String toString() {
        return "TaskSnapshot{taskId=" + taskId
            + ", gen=" + generation
            + ", state=" + state
            + "}";
    }
}
