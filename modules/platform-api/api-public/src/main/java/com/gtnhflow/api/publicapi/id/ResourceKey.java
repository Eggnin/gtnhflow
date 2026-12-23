package com.gtnhflow.api.publicapi.id;

import java.util.Objects;

/**
 * Canonical identifier unifying physical aliases of a shared resource (for example, two halves of
 * a connected double container) for locking and unresolved-effect restriction isolation.
 */
public final class ResourceKey {

    private final String namespace;
    private final DimensionId dimensionId;
    private final String canonicalId;

    public ResourceKey(String namespace, DimensionId dimensionId, String canonicalId) {
        this.namespace = requireNonBlank(namespace, "namespace");
        this.dimensionId = Objects.requireNonNull(dimensionId, "dimensionId");
        this.canonicalId = requireNonBlank(canonicalId, "canonicalId");
    }

    public String namespace() {
        return namespace;
    }

    public DimensionId dimensionId() {
        return dimensionId;
    }

    public String canonicalId() {
        return canonicalId;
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
        if (!(o instanceof ResourceKey)) {
            return false;
        }
        ResourceKey other = (ResourceKey) o;
        return namespace.equals(other.namespace)
            && dimensionId.equals(other.dimensionId)
            && canonicalId.equals(other.canonicalId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(namespace, dimensionId, canonicalId);
    }

    @Override
    public String toString() {
        return namespace + "@" + dimensionId + ":" + canonicalId;
    }
}
