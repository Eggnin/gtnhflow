package com.gtnhflow.api.publicapi.id;

import java.util.Objects;

/**
 * Identity bound after confirmed container open, tying together task, target, server windowId,
 * and client open sequence to defeat server windowId reuse (specs/platform-core.md §1).
 */
public final class ContainerSessionId {

    private final TaskId taskId;
    private final TargetRef targetRef;
    private final int windowId;
    private final long openSequence;

    public ContainerSessionId(TaskId taskId, TargetRef targetRef, int windowId, long openSequence) {
        this.taskId = Objects.requireNonNull(taskId, "taskId");
        this.targetRef = Objects.requireNonNull(targetRef, "targetRef");
        this.windowId = windowId;
        if (openSequence < 1L) {
            throw new IllegalArgumentException("openSequence must be >= 1, got " + openSequence);
        }
        this.openSequence = openSequence;
    }

    public TaskId taskId() {
        return taskId;
    }

    public TargetRef targetRef() {
        return targetRef;
    }

    public int windowId() {
        return windowId;
    }

    public long openSequence() {
        return openSequence;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ContainerSessionId)) {
            return false;
        }
        ContainerSessionId other = (ContainerSessionId) o;
        return windowId == other.windowId
            && openSequence == other.openSequence
            && taskId.equals(other.taskId)
            && targetRef.equals(other.targetRef);
    }

    @Override
    public int hashCode() {
        return Objects.hash(taskId, targetRef, windowId, openSequence);
    }

    @Override
    public String toString() {
        return "ContainerSessionId{task=" + taskId
            + ", windowId=" + windowId
            + ", seq=" + openSequence
            + ", target=" + targetRef.position()
            + "}";
    }
}
