package com.gtnhflow.api.publicapi.id;

import java.util.Objects;
import java.util.Optional;

/**
 * Unique identifier allocated for each distinct atomic action attempt.
 *
 * <p>Retries MUST allocate a fresh {@code ActionId} and optionally link {@link #previousActionId()}
 * rather than reusing identifiers or using timestamps (specs/platform-core.md §1).
 */
public final class ActionId {

    private final String value;
    private final ActionId previousActionId;

    public ActionId(String value) {
        this(value, null);
    }

    public ActionId(String value, ActionId previousActionId) {
        Objects.requireNonNull(value, "value");
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("ActionId must not be blank");
        }
        if (previousActionId != null && trimmed.equals(previousActionId.value)) {
            throw new IllegalArgumentException("ActionId cannot reference itself as previousActionId");
        }
        this.value = trimmed;
        this.previousActionId = previousActionId;
    }

    public String value() {
        return value;
    }

    public Optional<ActionId> previousActionId() {
        return Optional.ofNullable(previousActionId);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ActionId)) {
            return false;
        }
        ActionId other = (ActionId) o;
        return value.equals(other.value) && Objects.equals(previousActionId, other.previousActionId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(value, previousActionId);
    }

    @Override
    public String toString() {
        return previousActionId == null ? value : value + "(prev=" + previousActionId.value + ")";
    }
}
