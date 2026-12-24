package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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

    /** One player review for an indivisible transfer, indexed by every affected physical key. */
    void addGroup(WorldKey worldKey, UnresolvedRestriction review, Set<ResourceKey> physicalKeys) {
        Map<ResourceKey, UnresolvedRestriction> map = bucket(worldKey, true);
        for (ResourceKey key : physicalKeys) {
            map.put(key, review);
        }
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
        return Collections.unmodifiableList(new ArrayList<>(new LinkedHashSet<>(map.values())));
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
        UnresolvedRestriction review = map.get(canonical);
        if (review == null || !review.resourceKey().equals(canonical)) {
            return Optional.empty();
        }
        map.values().removeIf(item -> item == review);
        return Optional.of(review);
    }

    enum SyncRejection {
        NO_RESTRICTION("该资源没有待核对的操作"),
        SESSION_MISMATCH("快照或目标不属于当前会话"),
        RESOURCE_MISMATCH("快照的资源或维度与待核对资源不符"),
        UNTRUSTED_SOURCE("证据并非容器同步记录"),
        UNTRUSTED_SLOT_ORDER("无法确认同步槽位顺序"),
        EMPTY_SNAPSHOT("同步记录没有槽位数据"),
        STALE_SNAPSHOT("采样时间未晚于未决限制的建立时间"),
        MISSING_EFFECT_PROOF("缺少开窗轮次及动作后槽位和光标的预期与实测对照，请玩家核对现场");

        final String message;

        SyncRejection(String message) {
            this.message = message;
        }
    }

    SyncRejection syncRejection(
        Optional<UnresolvedRestriction> restriction, SessionId activeSessionId, ContainerInventorySnapshot sync) {
        if (!restriction.isPresent()) {
            return SyncRejection.NO_RESTRICTION;
        }
        if (!sync.stamp().sessionId().equals(activeSessionId) || !sync.targetRef().sessionId().equals(activeSessionId)) {
            return SyncRejection.SESSION_MISMATCH;
        }
        UnresolvedRestriction pending = restriction.get();
        if (!pending.resourceKey().equals(lockManager.canonicalize(sync.targetRef().resourceKey()))
            || !pending.dimensionId().equals(sync.stamp().dimensionId())
            || !pending.dimensionId().equals(sync.targetRef().dimensionId())) {
            return SyncRejection.RESOURCE_MISMATCH;
        }
        if (sync.stamp().telemetrySource() != TelemetrySource.CONTAINER_SYNC) {
            return SyncRejection.UNTRUSTED_SOURCE;
        }
        if (!sync.slotOrderTrusted()) {
            return SyncRejection.UNTRUSTED_SLOT_ORDER;
        }
        if (sync.itemSlots().isEmpty() && sync.fluidSlots().isEmpty()) {
            return SyncRejection.EMPTY_SNAPSHOT;
        }
        if (sync.stamp().capturedAtMonotonicNanos() <= pending.createdAtMonotonicNanos()) {
            return SyncRejection.STALE_SNAPSHOT;
        }
        return SyncRejection.MISSING_EFFECT_PROOF;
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
