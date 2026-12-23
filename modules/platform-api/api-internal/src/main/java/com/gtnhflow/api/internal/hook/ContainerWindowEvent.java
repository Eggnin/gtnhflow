package com.gtnhflow.api.internal.hook;

import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.model.BlockPos3;

/**
 * Immutable window-open event payload forwarded from {@code platform-mixins} without retaining
 * Minecraft GUI or Container instances.
 */
public final class ContainerWindowEvent {

    private final int windowId;
    private final String containerTypeName;
    private final BlockPos3 targetPosition;
    private final long receivedAtMonotonicNanos;

    public ContainerWindowEvent(
        int windowId,
        String containerTypeName,
        BlockPos3 targetPosition,
        long receivedAtMonotonicNanos) {
        this.windowId = windowId;
        this.containerTypeName = containerTypeName == null ? "" : containerTypeName;
        this.targetPosition = targetPosition;
        this.receivedAtMonotonicNanos = receivedAtMonotonicNanos;
    }

    public int windowId() {
        return windowId;
    }

    public String containerTypeName() {
        return containerTypeName;
    }

    public Optional<BlockPos3> targetPosition() {
        return Optional.ofNullable(targetPosition);
    }

    public long receivedAtMonotonicNanos() {
        return receivedAtMonotonicNanos;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ContainerWindowEvent)) {
            return false;
        }
        ContainerWindowEvent other = (ContainerWindowEvent) o;
        return windowId == other.windowId
            && receivedAtMonotonicNanos == other.receivedAtMonotonicNanos
            && containerTypeName.equals(other.containerTypeName)
            && Objects.equals(targetPosition, other.targetPosition);
    }

    @Override
    public int hashCode() {
        return Objects.hash(windowId, containerTypeName, targetPosition, receivedAtMonotonicNanos);
    }

    @Override
    public String toString() {
        return "ContainerWindowEvent{windowId=" + windowId + ", type='" + containerTypeName + "'}";
    }
}
