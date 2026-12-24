package com.gtnhflow.platform.runtime;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.perception.WorldPerception;

/**
 * All-or-nothing group resource lock manager with canonical alias resolution and token-guarded
 * release (ARCHITECTURE_RULES.md §6.2, specs/platform-core.md §3, R04).
 */
public final class ResourceLockManager {

    // Restrictions are bucketed by player profile. Its cursor follows the player across dimensions.
    static final ResourceKey PLAYER_CURSOR = new ResourceKey("player", new DimensionId(0), "cursor");

    private final RuntimeIdGenerator idGenerator;
    private final Map<ResourceKey, ResourceLockHandle> activeLocks =
        new LinkedHashMap<ResourceKey, ResourceLockHandle>();
    private final Map<ResourceKey, ResourceKey> registeredAliases = new LinkedHashMap<ResourceKey, ResourceKey>();

    public ResourceLockManager(RuntimeIdGenerator idGenerator) {
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
    }

    public void registerAlias(ResourceKey aliasKey, ResourceKey canonicalKey) {
        Objects.requireNonNull(aliasKey, "aliasKey");
        Objects.requireNonNull(canonicalKey, "canonicalKey");
        registeredAliases.put(aliasKey, canonicalKey);
    }

    public void clearAliases() {
        registeredAliases.clear();
    }

    public ResourceKey canonicalize(ResourceKey key) {
        Objects.requireNonNull(key, "key");
        ResourceKey current = key;
        int hops = 0;
        while (registeredAliases.containsKey(current) && hops < 8) {
            ResourceKey next = registeredAliases.get(current);
            if (next.equals(current)) {
                break;
            }
            current = next;
            hops++;
        }
        return current;
    }

    public Set<ResourceKey> canonicalizeGroup(ActionRequest request, WorldPerception perception) {
        TargetRef targetRef = request.targetRef();
        Set<ResourceKey> requiredResources = request.requiredResources();
        ResourceKey targetCanonical = targetRef.resourceKey();
        if (perception != null) {
            Optional<ResourceKey> perceivedCanonical =
                perception.canonicalResourceKey(targetRef.dimensionId(), targetRef.position());
            if (perceivedCanonical.isPresent()) {
                targetCanonical = perceivedCanonical.get();
            }
        }
        targetCanonical = canonicalize(targetCanonical);

        Set<ResourceKey> group = new LinkedHashSet<ResourceKey>();
        group.add(targetCanonical);
        if (requiredResources != null) {
            for (ResourceKey raw : requiredResources) {
                if (raw.equals(targetRef.resourceKey())) {
                    group.add(targetCanonical);
                } else {
                    group.add(canonicalize(raw));
                }
            }
        }
        if (request.actionKind() == ActionKind.CONTAINER_CLICK || request.actionKind() == ActionKind.ATOMIC_TRANSFER) {
            String direction = request.parameters().get("operationDirection");
            if ("PICKUP_TO_CURSOR".equalsIgnoreCase(direction) || "PLACE_FROM_CURSOR".equalsIgnoreCase(direction)) {
                group.add(PLAYER_CURSOR);
            }
        }
        return Collections.unmodifiableSet(group);
    }

    public LockAcquireResult tryAcquireGroup(
        TaskId taskId,
        TaskGeneration generation,
        Set<ResourceKey> canonicalKeys) {
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(generation, "generation");
        Objects.requireNonNull(canonicalKeys, "canonicalKeys");

        Set<ResourceKey> resolved = new LinkedHashSet<ResourceKey>();
        for (ResourceKey key : canonicalKeys) {
            resolved.add(canonicalize(key));
        }

        for (ResourceKey key : resolved) {
            ResourceLockHandle existing = activeLocks.get(key);
            if (existing != null) {
                return LockAcquireResult.busy(key, existing);
            }
        }

        ResourceLockHandle handle = new ResourceLockHandle(
            idGenerator.nextLockTokenId(),
            taskId,
            generation,
            resolved);
        for (ResourceKey key : resolved) {
            activeLocks.put(key, handle);
        }
        return LockAcquireResult.acquired(handle);
    }

    /**
     * Releases only locks still owned by {@code handle}'s exact token ID. Late or duplicate
     * releases from a prior holder never affect a newer holder (R04).
     */
    public boolean release(ResourceLockHandle handle) {
        if (handle == null) {
            return false;
        }
        boolean releasedAny = false;
        for (ResourceKey key : handle.lockedResources()) {
            ResourceLockHandle current = activeLocks.get(key);
            if (current != null && current.tokenId() == handle.tokenId()) {
                activeLocks.remove(key);
                releasedAny = true;
            }
        }
        return releasedAny;
    }

    public boolean isHandleActive(ResourceLockHandle handle) {
        if (handle == null) {
            return false;
        }
        for (ResourceKey key : handle.lockedResources()) {
            ResourceLockHandle current = activeLocks.get(key);
            if (current == null || current.tokenId() != handle.tokenId()) {
                return false;
            }
        }
        return true;
    }

    public void releaseAllForTask(TaskId taskId) {
        Objects.requireNonNull(taskId, "taskId");
        Set<ResourceKey> toRemove = new LinkedHashSet<ResourceKey>();
        for (Map.Entry<ResourceKey, ResourceLockHandle> entry : activeLocks.entrySet()) {
            if (entry.getValue().taskId().equals(taskId)) {
                toRemove.add(entry.getKey());
            }
        }
        for (ResourceKey key : toRemove) {
            activeLocks.remove(key);
        }
    }

    public void releaseAll() {
        activeLocks.clear();
    }

    public Optional<ResourceLockHandle> currentHolder(ResourceKey key) {
        return Optional.ofNullable(activeLocks.get(canonicalize(key)));
    }

    public int activeLockCount() {
        return activeLocks.size();
    }

    public static final class LockAcquireResult {

        private final boolean acquired;
        private final ResourceLockHandle handle;
        private final ResourceKey conflictingResource;
        private final ResourceLockHandle conflictingHolder;

        private LockAcquireResult(
            boolean acquired,
            ResourceLockHandle handle,
            ResourceKey conflictingResource,
            ResourceLockHandle conflictingHolder) {
            this.acquired = acquired;
            this.handle = handle;
            this.conflictingResource = conflictingResource;
            this.conflictingHolder = conflictingHolder;
        }

        public static LockAcquireResult acquired(ResourceLockHandle handle) {
            return new LockAcquireResult(true, Objects.requireNonNull(handle, "handle"), null, null);
        }

        public static LockAcquireResult busy(ResourceKey conflictingResource, ResourceLockHandle conflictingHolder) {
            return new LockAcquireResult(
                false,
                null,
                Objects.requireNonNull(conflictingResource, "conflictingResource"),
                Objects.requireNonNull(conflictingHolder, "conflictingHolder"));
        }

        public boolean isAcquired() {
            return acquired;
        }

        public Optional<ResourceLockHandle> handle() {
            return Optional.ofNullable(handle);
        }

        public Optional<ResourceKey> conflictingResource() {
            return Optional.ofNullable(conflictingResource);
        }

        public Optional<ResourceLockHandle> conflictingHolder() {
            return Optional.ofNullable(conflictingHolder);
        }
    }
}
