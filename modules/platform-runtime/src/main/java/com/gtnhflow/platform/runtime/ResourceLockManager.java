package com.gtnhflow.platform.runtime;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.internal.permit.AtomicResourceScope;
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
    private static final ResourceKey SELECTION = new ResourceKey("player", new DimensionId(0), "selection");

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
        if (aliasKey.equals(canonicalKey)) {
            registeredAliases.remove(aliasKey);
        } else {
            if (canonicalize(canonicalKey).equals(aliasKey)) {
                throw new IllegalArgumentException("Resource alias cycle");
            }
            registeredAliases.put(aliasKey, canonicalKey);
        }
    }

    public void clearAliases() {
        registeredAliases.clear();
    }

    public ResourceKey canonicalize(ResourceKey key) {
        Objects.requireNonNull(key, "key");
        ResourceKey current = key;
        while (registeredAliases.containsKey(current)) {
            current = registeredAliases.get(current);
        }
        return current;
    }

    /** Resolve all aliases before acquiring any lock. A second resolution at G07 must agree. */
    Map<ResourceKey, ResourceKey> resolveBindings(ActionRequest request, WorldPerception perception) {
        TargetRef target = request.targetRef();
        ResourceKey physical = "storage.portable".equals(target.resourceKey().namespace())
            && perception.heldStorageTarget().filter(target::equals).isPresent()
            ? target.resourceKey() : perception.canonicalResourceKey(target.dimensionId(), target.position())
                .orElse(target.resourceKey());
        Map<ResourceKey, ResourceKey> bindings = new LinkedHashMap<>();
        for (ResourceKey key : request.requiredResources()) {
            bindings.put(key, canonicalize(key.equals(target.resourceKey()) ? physical : key));
        }
        if (request.actionKind() == ActionKind.SELECT_HOTBAR_SLOT) {
            bindings.put(SELECTION, canonicalize(SELECTION));
            bindings.put(PLAYER_CURSOR, canonicalize(PLAYER_CURSOR));
            for (int i = 0; i < 9; i++) bindPlayerSlot(bindings, i);
        }
        if (request.actionKind() == ActionKind.CONTAINER_CLICK || request.actionKind() == ActionKind.ATOMIC_TRANSFER) {
            String direction = request.parameters().get("operationDirection");
            boolean fromPlayer = "PICKUP_CARRIER".equals(direction) || "PICKUP_PLAYER".equals(direction)
                || "PICKUP_FOR_SPLIT".equals(direction);
            boolean intoPlayer = "PLACE_FROM_CURSOR".equalsIgnoreCase(direction) || "SPLIT_TO_PLAYER".equals(direction);
            if ("FILL_CARRIER".equals(direction) || fromPlayer || intoPlayer || "PLACE_IN_SLOT".equals(direction)
                || "INSERT_CARRIER".equals(direction) || "RETURN_ONE_TO_INPUT".equals(direction)
                || "TAKE_SINGLE".equals(direction) || "PICKUP_TO_CURSOR".equalsIgnoreCase(direction)
                || "PICKUP_HALF".equalsIgnoreCase(direction) || "RETURN_ONE_TO_SOURCE".equalsIgnoreCase(direction)) {
                bindings.put(PLAYER_CURSOR, canonicalize(PLAYER_CURSOR));
            }
            if (intoPlayer || fromPlayer) {
                String raw = request.parameters().get(fromPlayer ? "sourceSlot" : "targetSlot");
                if (raw != null) {
                    int slot = Integer.parseInt(raw.trim());
                    if (slot >= 0 && slot < 36) bindPlayerSlot(bindings, slot);
                }
            } else if (quickTransfer(request) || request.actionKind() == ActionKind.ATOMIC_TRANSFER) {
                // The destination of a quick transfer is chosen by the container.
                for (int i = 0; i < 36; i++) bindPlayerSlot(bindings, i);
            }
        }
        return Collections.unmodifiableMap(bindings);
    }

    static boolean quickTransfer(ActionRequest request) {
        String direction = request.parameters().getOrDefault("operationDirection", "WITHDRAW");
        return request.actionKind() == ActionKind.CONTAINER_CLICK
            && ("SHIFT_TRANSFER".equalsIgnoreCase(direction) || ("WITHDRAW".equalsIgnoreCase(direction)
                && Integer.parseInt(request.parameters().getOrDefault("clickMode", "0").trim()) == 1));
    }

    static ResourceKey playerSlot(int index) {
        return new ResourceKey("player", PLAYER_CURSOR.dimensionId(), "slot:" + index);
    }

    private void bindPlayerSlot(Map<ResourceKey, ResourceKey> bindings, int index) {
        ResourceKey slot = playerSlot(index);
        bindings.put(slot, canonicalize(slot));
    }

    static AtomicResourceScope atomicScope(ActionRequest request, Map<ResourceKey, ResourceKey> bindings) {
        ResourceKey target = bindings.get(request.targetRef().resourceKey());
        Set<ResourceKey> effects = new LinkedHashSet<>();
        switch (request.actionKind()) {
            case SELECT_HOTBAR_SLOT:
                effects.add(bindings.get(SELECTION));
                break;
            case ACTIVE_PROBE:
                break;
            case OPEN_CONTAINER:
            case CLOSE_CONTAINER:
                // Auxiliary locks cannot be modified by a window lifecycle action.
                effects.add(target);
                break;
            case CONTAINER_CLICK:
                if ("PLACE_FROM_CURSOR".equalsIgnoreCase(request.parameters().get("operationDirection"))
                    || "SPLIT_TO_PLAYER".equals(request.parameters().get("operationDirection"))
                    || "PICKUP_FOR_SPLIT".equals(request.parameters().get("operationDirection"))
                    || "PICKUP_PLAYER".equals(request.parameters().get("operationDirection"))
                    || "PICKUP_CARRIER".equals(request.parameters().get("operationDirection"))) {
                    // The open container is locked for identity only; this click targets a player slot.
                    bindings.forEach((key, physical) -> {
                        if (!key.equals(request.targetRef().resourceKey())) effects.add(physical);
                    });
                    break;
                }
                effects.addAll(bindings.values());
                break;
            default:
                effects.addAll(bindings.values());
        }
        return new AtomicResourceScope(bindings, effects);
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
