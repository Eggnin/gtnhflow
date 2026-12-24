package com.gtnhflow.platform.runtime;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;

/**
 * Immutable ownership token representing a single atomic group lock acquisition.
 *
 * <p>Token identity guarantees that a delayed release from a previous holder can never release a
 * newer holder's lock on the same {@link ResourceKey} (R04).
 */
public final class ResourceLockHandle {

    private final long tokenId;
    private final TaskId taskId;
    private final TaskGeneration generation;
    private final Set<ResourceKey> lockedResources;

    public ResourceLockHandle(
        long tokenId,
        TaskId taskId,
        TaskGeneration generation,
        Set<ResourceKey> lockedResources) {
        if (tokenId < 1L) {
            throw new IllegalArgumentException("tokenId must be >= 1");
        }
        this.tokenId = tokenId;
        this.taskId = Objects.requireNonNull(taskId, "taskId");
        this.generation = Objects.requireNonNull(generation, "generation");
        Objects.requireNonNull(lockedResources, "lockedResources");
        this.lockedResources = Collections.unmodifiableSet(new LinkedHashSet<ResourceKey>(lockedResources));
    }

    public long tokenId() {
        return tokenId;
    }

    public TaskId taskId() {
        return taskId;
    }

    public TaskGeneration generation() {
        return generation;
    }

    public Set<ResourceKey> lockedResources() {
        return lockedResources;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ResourceLockHandle)) {
            return false;
        }
        ResourceLockHandle other = (ResourceLockHandle) o;
        return tokenId == other.tokenId
            && taskId.equals(other.taskId)
            && generation.equals(other.generation)
            && lockedResources.equals(other.lockedResources);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tokenId, taskId, generation, lockedResources);
    }

    @Override
    public String toString() {
        return "ResourceLockHandle{token=" + tokenId
            + ", task=" + taskId
            + ", gen=" + generation
            + ", resources=" + lockedResources.size()
            + "}";
    }
}
