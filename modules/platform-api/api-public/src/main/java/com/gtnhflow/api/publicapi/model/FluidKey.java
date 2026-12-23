package com.gtnhflow.api.publicapi.model;

import java.util.Objects;
import java.util.Optional;

/**
 * Exact fluid identity key defined by fluid registry name and equivalence-relevant NBT digest.
 *
 * <p>Volume is strictly separated from identity (specs/platform-core.md §1).
 */
public final class FluidKey {

    private final String registryName;
    private final NbtDigest equivalenceNbt;

    public FluidKey(String registryName) {
        this(registryName, null);
    }

    public FluidKey(String registryName, NbtDigest equivalenceNbt) {
        this.registryName = requireNonBlank(registryName, "registryName");
        this.equivalenceNbt = (equivalenceNbt != null && !equivalenceNbt.isEmpty()) ? equivalenceNbt : null;
    }

    public String registryName() {
        return registryName;
    }

    public Optional<NbtDigest> equivalenceNbt() {
        return Optional.ofNullable(equivalenceNbt);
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
        if (!(o instanceof FluidKey)) {
            return false;
        }
        FluidKey other = (FluidKey) o;
        return registryName.equals(other.registryName) && Objects.equals(equivalenceNbt, other.equivalenceNbt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(registryName, equivalenceNbt);
    }

    @Override
    public String toString() {
        return equivalenceNbt == null
            ? "fluid:" + registryName
            : "fluid:" + registryName + "#" + equivalenceNbt.canonicalHash();
    }
}
