package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;

/**
 * Precise {@link ResourceKey}-scoped registry of unresolved restrictions raised when an action
 * terminates in {@code UNKNOWN} or is interrupted while {@code PENDING} (specs/platform-core.md §4, R02).
 *
 * <p>Restrictions are strictly isolated per {@link WorldKey} and canonical {@link ResourceKey} so
 * unrelated resources and other worlds remain unaffected.
 */
public final class UnresolvedRestrictionRegistry {

    private static final String DEFAULT_WORLD_BUCKET = "__default__";

    private final ResourceLockManager lockManager;
    private final Map<String, Map<ResourceKey, UnresolvedRestriction>> restrictionsByWorld =
        new LinkedHashMap<String, Map<ResourceKey, UnresolvedRestriction>>();

    public UnresolvedRestrictionRegistry(ResourceLockManager lockManager) {
        this.lockManager = Objects.requireNonNull(lockManager, "lockManager");
    }

    public void addRestriction(WorldKey worldKey, UnresolvedRestriction restriction) {
        Objects.requireNonNull(restriction, "restriction");
        ResourceKey canonical = lockManager.canonicalize(restriction.resourceKey());
        UnresolvedRestriction normalized = canonical.equals(restriction.resourceKey())
            ? restriction
            : new UnresolvedRestriction(
                canonical,
                restriction.taskId(),
                restriction.actionId(),
                restriction.reasonCode(),
                restriction.expectedSummary(),
                restriction.observedSummary(),
                restriction.dimensionId(),
                restriction.location(),
                restriction.createdAtMonotonicNanos());
        bucket(worldKey, true).put(canonical, normalized);
    }

    public Optional<UnresolvedRestriction> findAnyRestriction(WorldKey worldKey, Set<ResourceKey> canonicalKeys) {
        Map<ResourceKey, UnresolvedRestriction> map = bucket(worldKey, false);
        if (map == null || map.isEmpty()) {
            return Optional.empty();
        }
        for (ResourceKey key : canonicalKeys) {
            UnresolvedRestriction found = map.get(lockManager.canonicalize(key));
            if (found != null) {
                return Optional.of(found);
            }
        }
        return Optional.empty();
    }

    public Optional<UnresolvedRestriction> getRestriction(WorldKey worldKey, ResourceKey resourceKey) {
        Objects.requireNonNull(resourceKey, "resourceKey");
        Map<ResourceKey, UnresolvedRestriction> map = bucket(worldKey, false);
        if (map == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(map.get(lockManager.canonicalize(resourceKey)));
    }

    public List<UnresolvedRestriction> listRestrictions(WorldKey worldKey) {
        Map<ResourceKey, UnresolvedRestriction> map = bucket(worldKey, false);
        if (map == null || map.isEmpty()) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(new ArrayList<UnresolvedRestriction>(map.values()));
    }

    public boolean hasRestrictionsForTask(WorldKey worldKey, TaskId taskId) {
        Objects.requireNonNull(taskId, "taskId");
        Map<ResourceKey, UnresolvedRestriction> map = bucket(worldKey, false);
        if (map == null || map.isEmpty()) {
            return false;
        }
        for (UnresolvedRestriction restriction : map.values()) {
            if (restriction.taskId().equals(taskId)) {
                return true;
            }
        }
        return false;
    }

    public Optional<UnresolvedRestriction> clearExplicitly(WorldKey worldKey, ResourceKey resourceKey) {
        Objects.requireNonNull(resourceKey, "resourceKey");
        Map<ResourceKey, UnresolvedRestriction> map = bucket(worldKey, false);
        if (map == null) {
            return Optional.empty();
        }
        ResourceKey canonical = lockManager.canonicalize(resourceKey);
        UnresolvedRestriction removed = map.remove(canonical);
        if (removed == null && !canonical.equals(resourceKey)) {
            removed = map.remove(resourceKey);
        }
        return Optional.ofNullable(removed);
    }

    /**
     * Automatically clears a restriction only when presented with trusted open-window sync evidence
     * matching the active session, dimension, and canonical resource key (specs/platform-core.md §4).
     */
    public Optional<UnresolvedRestriction> clearWithTrustedSync(
        WorldKey worldKey,
        SessionId activeSessionId,
        ResourceKey resourceKey,
        ContainerInventorySnapshot syncSnapshot) {
        Objects.requireNonNull(resourceKey, "resourceKey");
        Objects.requireNonNull(syncSnapshot, "syncSnapshot");
        if (activeSessionId == null) {
            return Optional.empty();
        }
        if (syncSnapshot.stamp().telemetrySource() != TelemetrySource.CONTAINER_SYNC) {
            return Optional.empty();
        }
        if (!syncSnapshot.slotOrderTrusted()) {
            return Optional.empty();
        }
        if (!syncSnapshot.stamp().sessionId().equals(activeSessionId)) {
            return Optional.empty();
        }
        ResourceKey canonicalRequested = lockManager.canonicalize(resourceKey);
        ResourceKey canonicalSync = lockManager.canonicalize(syncSnapshot.targetRef().resourceKey());
        if (!canonicalRequested.equals(canonicalSync)) {
            return Optional.empty();
        }
        return clearExplicitly(worldKey, canonicalRequested);
    }

    private Map<ResourceKey, UnresolvedRestriction> bucket(WorldKey worldKey, boolean create) {
        String key = worldKey == null
            ? DEFAULT_WORLD_BUCKET
            : worldKey.mode().name() + "|" + worldKey.profileId() + "|" + worldKey.playerId();
        Map<ResourceKey, UnresolvedRestriction> existing = restrictionsByWorld.get(key);
        if (existing == null && create) {
            existing = new LinkedHashMap<ResourceKey, UnresolvedRestriction>();
            restrictionsByWorld.put(key, existing);
        }
        return existing;
    }
}
