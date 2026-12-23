package com.gtnhflow.api.publicapi.id;

/**
 * Monotonic generation counter for a task. Pause, cancel, emergency stop, or session invalidation
 * revokes the current generation; resuming allocates a strictly higher generation.
 */
public final class TaskGeneration implements Comparable<TaskGeneration> {

    public static final TaskGeneration INITIAL = new TaskGeneration(1L);

    private final long value;

    public TaskGeneration(long value) {
        if (value < 1L) {
            throw new IllegalArgumentException("TaskGeneration must be >= 1, got " + value);
        }
        this.value = value;
    }

    public long value() {
        return value;
    }

    public TaskGeneration next() {
        if (value == Long.MAX_VALUE) {
            throw new IllegalStateException("TaskGeneration overflow");
        }
        return new TaskGeneration(value + 1L);
    }

    @Override
    public int compareTo(TaskGeneration other) {
        return Long.compare(this.value, other.value);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof TaskGeneration)) {
            return false;
        }
        return value == ((TaskGeneration) o).value;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(value);
    }

    @Override
    public String toString() {
        return "gen:" + value;
    }
}
