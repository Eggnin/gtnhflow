package com.gtnhflow.api.publicapi.model;

import java.util.Objects;
import java.util.Optional;

/**
 * Exact item identity key defined by registry name, metadata, and equivalence-relevant NBT digest.
 *
 * <p>Quantity is strictly separated from identity; display names are never used for equality
 * (specs/platform-core.md §1).
 */
public final class ItemKey {

    private final String registryName;
    private final int meta;
    private final NbtDigest equivalenceNbt;

    public ItemKey(String registryName, int meta) {
        this(registryName, meta, null);
    }

    public ItemKey(String registryName, int meta, NbtDigest equivalenceNbt) {
        this.registryName = requireNonBlank(registryName, "registryName");
        if (meta < 0) {
            throw new IllegalArgumentException("ItemKey meta must be >= 0, got " + meta);
        }
        this.meta = meta;
        this.equivalenceNbt = (equivalenceNbt != null && !equivalenceNbt.isEmpty()) ? equivalenceNbt : null;
    }

    public String registryName() {
        return registryName;
    }

    public int meta() {
        return meta;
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
        if (!(o instanceof ItemKey)) {
            return false;
        }
        ItemKey other = (ItemKey) o;
        return meta == other.meta
            && registryName.equals(other.registryName)
            && Objects.equals(equivalenceNbt, other.equivalenceNbt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(registryName, meta, equivalenceNbt);
    }

    @Override
    public String toString() {
        return equivalenceNbt == null
            ? registryName + "@" + meta
            : registryName + "@" + meta + "#" + equivalenceNbt.canonicalHash();
    }
}
