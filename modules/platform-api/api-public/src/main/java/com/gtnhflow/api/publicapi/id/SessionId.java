package com.gtnhflow.api.publicapi.id;

import java.util.Objects;

/**
 * Unique runtime session identifier allocated on world join, reconnect, dimension change,
 * respawn, or player entity replacement.
 */
public final class SessionId {

    private final String value;

    public SessionId(String value) {
        Objects.requireNonNull(value, "value");
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("SessionId must not be blank");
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
        if (!(o instanceof SessionId)) {
            return false;
        }
        return value.equals(((SessionId) o).value);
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
