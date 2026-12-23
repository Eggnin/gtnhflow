package com.gtnhflow.api.publicapi.id;

import java.util.Objects;

/**
 * Unique identifier for a logical step within a task.
 */
public final class StepId {

    private final String value;

    public StepId(String value) {
        Objects.requireNonNull(value, "value");
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("StepId must not be blank");
        }
        this.value = trimmed;
    }

    public String value() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof StepId)) {
            return false;
        }
        return value.equals(((StepId) o).value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return value;
    }
}
