package com.gtnhflow.api.publicapi.gate;

import java.util.Objects;

/**
 * Single typed dimension in a data-driven {@link CostVector}, keeping units explicit so
 * incompatible quantities are never blindly summed (ARCHITECTURE_RULES.md §5.3).
 */
public final class CostComponent {

    private final String dimensionKey;
    private final String unit;
    private final double value;

    public CostComponent(String dimensionKey, String unit, double value) {
        this.dimensionKey = requireNonBlank(dimensionKey, "dimensionKey");
        this.unit = requireNonBlank(unit, "unit");
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            throw new IllegalArgumentException("CostComponent value must be finite, got " + value);
        }
        this.value = value;
    }

    public String dimensionKey() {
        return dimensionKey;
    }

    public String unit() {
        return unit;
    }

    public double value() {
        return value;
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
        if (!(o instanceof CostComponent)) {
            return false;
        }
        CostComponent other = (CostComponent) o;
        return Double.compare(value, other.value) == 0
            && dimensionKey.equals(other.dimensionKey)
            && unit.equals(other.unit);
    }

    @Override
    public int hashCode() {
        return Objects.hash(dimensionKey, unit, value);
    }

    @Override
    public String toString() {
        return dimensionKey + "=" + value + " " + unit;
    }
}
