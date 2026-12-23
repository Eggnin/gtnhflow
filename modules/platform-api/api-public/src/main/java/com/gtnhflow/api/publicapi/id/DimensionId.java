package com.gtnhflow.api.publicapi.id;

/**
 * Immutable numeric dimension identifier.
 */
public final class DimensionId {

    private final int value;

    public DimensionId(int value) {
        this.value = value;
    }

    public int value() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DimensionId)) {
            return false;
        }
        return value == ((DimensionId) o).value;
    }

    @Override
    public int hashCode() {
        return Integer.hashCode(value);
    }

    @Override
    public String toString() {
        return "dim:" + value;
    }
}
