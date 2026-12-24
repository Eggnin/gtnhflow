package com.gtnhflow.api.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.AtomicResourceScope;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;

final class AtomicResourceScopeTest {

    private final DimensionId dim = new DimensionId(1);
    private final SessionId session = new SessionId("session");
    private final TaskId task = new TaskId("task");
    private final ResourceKey endpoint = new ResourceKey("container", dim, "left");
    private final ResourceKey shared = new ResourceKey("container", dim, "both");
    private final ResourceKey cursor = new ResourceKey("player", new DimensionId(0), "cursor");
    private final TargetRef target = new TargetRef(session, dim, new BlockPos3(5, 64, 2), null, 3L, endpoint);
    private final ContainerSessionId window = new ContainerSessionId(task, target, 7, 1L);

    private ActionRequest intent(ActionKind kind, ContainerSessionId binding) {
        boolean probe = kind == ActionKind.ACTIVE_PROBE;
        return new ActionRequest(new ActionId("attempt"), task, TaskGeneration.INITIAL, new StepId("step"),
            "test", kind, kind.requiredExecutionMode(), target, probe ? AccessCapability.VIEW : AccessCapability.EXTRACT,
            binding, null, probe ? Collections.emptySet() : Collections.singleton(cursor),
            Collections.singletonMap("slot", "3"), 200L);
    }

    @Test
    void permitRetainsCanonicalEffectsAndKeepsExclusionOnlyLocksSeparate() {
        ResourceKey exclusion = new ResourceKey("player", dim, "input");
        Map<ResourceKey, ResourceKey> locks = new HashMap<>();
        locks.put(endpoint, shared);
        locks.put(cursor, cursor);
        locks.put(exclusion, exclusion);
        Set<ResourceKey> effects = new HashSet<>(Arrays.asList(shared, cursor));
        AtomicResourceScope scope = new AtomicResourceScope(locks, effects);
        ActionRequest click = intent(ActionKind.CONTAINER_CLICK, window);
        ActionPermit permit = new ActionPermit("once", click, scope, 100L, 200L);
        assertEquals(permit, new ActionPermit("once", click, new AtomicResourceScope(locks, effects), 100L, 200L));
        effects.add(exclusion);
        assertNotEquals(permit, new ActionPermit("once", click, new AtomicResourceScope(locks, effects), 100L, 200L));
        locks.clear();
        effects.clear();
        AtomicResourceScope bound = permit.resourceScope().get();
        assertEquals(shared, bound.lockBindings().get(endpoint));
        assertEquals(new HashSet<>(Arrays.asList(shared, cursor)), bound.possibleEffects());
        assertFalse(bound.possibleEffects().contains(exclusion));
        assertThrows(UnsupportedOperationException.class, bound.lockBindings()::clear);
        assertThrows(UnsupportedOperationException.class, bound.possibleEffects()::clear);
        assertEquals(window, permit.containerSessionId().get());
        assertEquals(click.parameters(), permit.boundParameters());
        assertThrows(IllegalArgumentException.class, () -> new ActionPermit("late", click, scope, 100L, 201L));
    }

    @Test
    void rejectUncoveredEffectsMissingLocksAndUnresolvedAliases() {
        Map<ResourceKey, ResourceKey> locks = new HashMap<>();
        locks.put(endpoint, shared);
        assertThrows(IllegalArgumentException.class, () -> new AtomicResourceScope(locks, Collections.singleton(cursor)));
        AtomicResourceScope missingCursor = new AtomicResourceScope(locks, Collections.singleton(shared));
        assertThrows(IllegalArgumentException.class, () -> new ActionPermit("once",
            intent(ActionKind.CONTAINER_CLICK, window), missingCursor, 100L, 200L));
        locks.put(shared, endpoint);
        assertThrows(IllegalArgumentException.class, () -> new AtomicResourceScope(locks, Collections.emptySet()));
        locks.put(shared, cursor);
        assertThrows(IllegalArgumentException.class, () -> new AtomicResourceScope(locks, Collections.emptySet()));
    }

    @Test
    void explicitReadOnlyScopeIsDifferentFromLegacyUnknownScope() {
        Map<ResourceKey, ResourceKey> locks = Collections.singletonMap(endpoint, shared);
        AtomicResourceScope readOnly = new AtomicResourceScope(locks, Collections.emptySet());
        ActionRequest probe = intent(ActionKind.ACTIVE_PROBE, null);
        ActionPermit bound = new ActionPermit("once", probe, readOnly, 100L, 200L);
        ActionPermit legacy = new ActionPermit("once", probe.actionId(), session, task, TaskGeneration.INITIAL,
            probe.actionKind(), target, null, probe.parameters(), 100L, 200L);
        assertFalse(legacy.resourceScope().isPresent());
        assertNotEquals(bound, legacy);
        assertThrows(IllegalArgumentException.class, () -> new ActionPermit("once", probe,
            new AtomicResourceScope(locks, Collections.singleton(shared)), 100L, 200L));
        assertThrows(NullPointerException.class, () -> new ActionPermit("once", probe, null, 100L, 200L));
    }

    @Test
    void writeAttemptsCannotDeclareAnEmptyEffectSet() {
        Map<ResourceKey, ResourceKey> locks = new HashMap<>();
        locks.put(endpoint, shared);
        locks.put(cursor, cursor);
        AtomicResourceScope readOnly = new AtomicResourceScope(locks, Collections.emptySet());
        assertThrows(IllegalArgumentException.class, () -> new ActionPermit("once",
            intent(ActionKind.CONTAINER_CLICK, window), readOnly, 100L, 200L));
        assertThrows(IllegalArgumentException.class,
            () -> new AtomicResourceScope(Collections.emptyMap(), Collections.emptySet()));
        assertThrows(IllegalArgumentException.class, () -> new AtomicResourceScope(locks, Collections.singleton(endpoint)));
        locks.put(cursor, null);
        assertThrows(NullPointerException.class, () -> new AtomicResourceScope(locks, Collections.emptySet()));
    }

    @Test
    void permitsAndLeasesRejectMixedSessionAndWindowIdentities() {
        SessionId stale = new SessionId("previous");
        assertThrows(IllegalArgumentException.class, () -> new ActionPermit("once", new ActionId("attempt"), stale,
            task, TaskGeneration.INITIAL, ActionKind.OPEN_CONTAINER, target, null, null, 1L, 2L));
        assertThrows(IllegalArgumentException.class, () -> new ControlLease("lease", stale, task, TaskGeneration.INITIAL,
            ActionKind.MOVE_TO_TARGET, target, 10, 1L, 2L, null));
        TargetRef replaced = new TargetRef(session, dim, target.position(), null, 4L, endpoint);
        for (ContainerSessionId invalid : Arrays.asList(
            new ContainerSessionId(new TaskId("other"), target, 7, 1L),
            new ContainerSessionId(task, replaced, 7, 1L),
            new ContainerSessionId(task, target, 0, 1L))) {
            assertThrows(IllegalArgumentException.class, () -> new ActionPermit("once", new ActionId("attempt"),
                session, task, TaskGeneration.INITIAL, ActionKind.CONTAINER_CLICK, target, invalid, null, 1L, 2L));
        }
    }
}
