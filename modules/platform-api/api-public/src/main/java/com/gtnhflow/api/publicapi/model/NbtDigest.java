package com.gtnhflow.api.publicapi.model;

import java.util.Objects;

/**
 * Pure canonical representation of equivalence-relevant NBT content without referencing Minecraft
 * NBT classes. Unknown tags MUST be compared by full canonical content rather than ignored
 * (specs/platform-core.md §1).
 */
public final class NbtDigest {

    public static final NbtDigest EMPTY = new NbtDigest("empty", "");

    private final String canonicalHash;
    private final String canonicalPayload;

    public NbtDigest(String canonicalHash, String canonicalPayload) {
        this.canonicalHash = requireNonBlank(canonicalHash, "canonicalHash");
        this.canonicalPayload = Objects.requireNonNull(canonicalPayload, "canonicalPayload");
    }

    public String canonicalHash() {
        return canonicalHash;
    }

    public String canonicalPayload() {
        return canonicalPayload;
    }

    public boolean isEmpty() {
        return canonicalPayload.isEmpty();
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
        if (!(o instanceof NbtDigest)) {
            return false;
        }
        NbtDigest other = (NbtDigest) o;
        return canonicalHash.equals(other.canonicalHash) && canonicalPayload.equals(other.canonicalPayload);
    }

    @Override
    public int hashCode() {
        return Objects.hash(canonicalHash, canonicalPayload);
    }

    @Override
    public String toString() {
        return "NbtDigest{" + canonicalHash + "}";
    }
}
