package com.gtnhflow.api.publicapi.gate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Ordered lexicographic numeric cost vector for data-driven candidate ranking without hardcoded
 * {@code if/else} chains (ARCHITECTURE_RULES.md §5.3).
 *
 * <p>Lower values represent preferred candidates at each tier. Comparison validates matching
 * dimension keys and units to avoid silently mixing incompatible units.
 */
public final class CostVector implements Comparable<CostVector> {

    private final List<CostComponent> components;

    public CostVector(List<CostComponent> components) {
        Objects.requireNonNull(components, "components");
        if (components.isEmpty()) {
            throw new IllegalArgumentException("CostVector must contain at least one component");
        }
        List<CostComponent> copy = new ArrayList<CostComponent>(components.size());
        for (CostComponent component : components) {
            copy.add(Objects.requireNonNull(component, "components element"));
        }
        this.components = Collections.unmodifiableList(copy);
    }

    public List<CostComponent> components() {
        return components;
    }

    @Override
    public int compareTo(CostVector other) {
        Objects.requireNonNull(other, "other");
        if (this.components.size() != other.components.size()) {
            throw new IllegalArgumentException(
                "Incompatible CostVector arity: " + this.components.size() + " vs " + other.components.size());
        }
        for (int i = 0; i < components.size(); i++) {
            CostComponent left = this.components.get(i);
            CostComponent right = other.components.get(i);
            if (!left.dimensionKey().equals(right.dimensionKey()) || !left.unit().equals(right.unit())) {
                throw new IllegalArgumentException(
                    "Incompatible CostComponent at index " + i + ": " + left + " vs " + right);
            }
            int cmp = Double.compare(left.value(), right.value());
            if (cmp != 0) {
                return cmp;
            }
        }
        return 0;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof CostVector)) {
            return false;
        }
        return components.equals(((CostVector) o).components);
    }

    @Override
    public int hashCode() {
        return components.hashCode();
    }

    @Override
    public String toString() {
        return "CostVector" + components;
    }
}
