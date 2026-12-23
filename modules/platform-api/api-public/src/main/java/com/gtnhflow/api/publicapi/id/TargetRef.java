package com.gtnhflow.api.publicapi.id;

import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.model.BlockPos3;

/**
 * Session-scoped, versioned reference to a physical target or endpoint in the world.
 */
public final class TargetRef {

    private final SessionId sessionId;
    private final DimensionId dimensionId;
    private final BlockPos3 position;
    private final String endpointId;
    private final long instanceVersion;
    private final ResourceKey resourceKey;

    public TargetRef(
        SessionId sessionId,
        DimensionId dimensionId,
        BlockPos3 position,
        String endpointId,
        long instanceVersion,
        ResourceKey resourceKey) {
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.dimensionId = Objects.requireNonNull(dimensionId, "dimensionId");
        this.position = Objects.requireNonNull(position, "position");
        this.endpointId = normalizeOptional(endpointId);
        if (instanceVersion < 0L) {
            throw new IllegalArgumentException("instanceVersion must be >= 0, got " + instanceVersion);
        }
        this.instanceVersion = instanceVersion;
        this.resourceKey = Objects.requireNonNull(resourceKey, "resourceKey");
    }

    public SessionId sessionId() {
        return sessionId;
    }

    public DimensionId dimensionId() {
        return dimensionId;
    }

    public BlockPos3 position() {
        return position;
    }

    public Optional<String> endpointId() {
        return Optional.ofNullable(endpointId);
    }

    public long instanceVersion() {
        return instanceVersion;
    }

    public ResourceKey resourceKey() {
        return resourceKey;
    }

    private static String normalizeOptional(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof TargetRef)) {
            return false;
        }
        TargetRef other = (TargetRef) o;
        return instanceVersion == other.instanceVersion
            && sessionId.equals(other.sessionId)
            && dimensionId.equals(other.dimensionId)
            && position.equals(other.position)
            && Objects.equals(endpointId, other.endpointId)
            && resourceKey.equals(other.resourceKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sessionId, dimensionId, position, endpointId, instanceVersion, resourceKey);
    }

    @Override
    public String toString() {
        return "TargetRef{session=" + sessionId
            + ", dim=" + dimensionId
            + ", pos=" + position
            + (endpointId != null ? ", endpoint=" + endpointId : "")
            + ", ver=" + instanceVersion
            + ", resource=" + resourceKey
            + "}";
    }
}
