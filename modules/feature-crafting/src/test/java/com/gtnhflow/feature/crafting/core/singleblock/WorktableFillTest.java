package com.gtnhflow.feature.crafting.core.singleblock;

import static java.util.Collections.emptyList;
import static java.util.Collections.singleton;
import static java.util.Collections.singletonList;
import static java.util.Collections.singletonMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.feature.crafting.core.planner.Material;
import com.gtnhflow.feature.crafting.core.planner.Recipe;

class WorktableFillTest {

    private final ItemKey iron = new ItemKey("test:iron", 1);
    private final ItemKey block = new ItemKey("test:block", 0);
    private final DimensionId dim = new DimensionId(0);
    private final TargetRef target = new TargetRef(new SessionId("s"), dim, new BlockPos3(1, 2, 3), null,
        1, new ResourceKey("block", dim, "table"));
    private final ContainerSessionId window = new ContainerSessionId(new TaskId("order"), target, 4, 1);
    private final Recipe recipe = new Recipe("block", Material.item(block), 1,
        singletonList(Recipe.Input.consume(Material.item(iron), 9)), new Recipe.Requirement("table", 0, 0, false),
        1, false, true);
    private final SlotSnapshot cursor = SlotSnapshot.empty(0);
    private final ActionId first = new ActionId("fill"), second = new ActionId("last");

    private ContainerInventorySnapshot frame(int version, int filled, int source, boolean result, int other) {
        List<SlotSnapshot> slots = new ArrayList<>();
        for (int index = 0; index < 46; index++) slots.add(SlotSnapshot.empty(index));
        if (result) slots.set(0, SlotSnapshot.occupied(0, block, 1));
        for (int i = 1; i <= 9; i++) {
            if (i == 4 && filled == 8) continue;
            if (filled > 0) slots.set(i, SlotSnapshot.occupied(i, iron, 1));
        }
        if (source > 0) slots.set(22, SlotSnapshot.occupied(22, iron, source));
        if (other > 0) slots.set(30, SlotSnapshot.occupied(30, iron, other));
        return new ContainerInventorySnapshot(target, new SnapshotStamp(target.sessionId(), dim,
            TelemetrySource.CONTAINER_SYNC, version, version, version), true, slots, emptyList());
    }

    private WorktableFill begin() {
        Map<Integer, Integer> sources = new LinkedHashMap<>();
        for (int i = 1; i <= 9; i++) sources.put(i, 22);
        return WorktableFill.begin(recipe, window, frame(1, 0, 9, false, 9), cursor, sources, 1, 500);
    }

    private ActionOutcome receipt(ActionId id, int units) {
        return new ActionOutcome(id, ActionOutcomeState.CONFIRMED, "", "", units,
            singleton(target.resourceKey()), 3, window);
    }

    @Test
    void keepsEightCellsAndOnlyConsumesTheNinthOnSecondReceipt() {
        WorktableFill start = begin();
        WorktableFill partial = start.reconcile(first, receipt(first, 8), frame(2, 8, 1, false, 9), cursor, 3);
        assertEquals(ActionOutcomeState.CONFIRMED, partial.state);
        assertEquals(singletonMap(4, 22), partial.remaining);
        assertEquals(singletonMap(22, 1L), partial.reserved);
        assertSame(partial, partial.reconcile(first, receipt(first, 8), frame(2, 8, 1, false, 9), cursor, 3));
        assertEquals(singletonMap(22, 9L), start.reserved);
        WorktableFill full = partial.reconcile(second, receipt(second, 1), frame(3, 9, 0, true, 9), cursor, 4);
        assertEquals(ActionOutcomeState.CONFIRMED, full.state);
        assertTrue(full.remaining.isEmpty());
        assertTrue(full.reserved.isEmpty());
        assertTrue(full.reason.contains("尚未收取"));
    }

    @Test
    void equalAggregateFromTheWrongSourceFreezesTheOrder() {
        WorktableFill bad = begin().reconcile(first, receipt(first, 8), frame(2, 8, 9, false, 1), cursor, 3);
        assertEquals(ActionOutcomeState.UNKNOWN, bad.state);
        assertEquals(singletonMap(22, 9L), bad.reserved);
        assertSame(bad, bad.reconcile(second, receipt(second, 9), frame(3, 9, 0, true, 9), cursor, 4));
    }

    @Test
    void countOnlyStaleSyncCursorAndPrematureResultAreInsufficient() {
        WorktableFill start = begin();
        ActionOutcome ok = receipt(first, 8);
        ContainerInventorySnapshot eight = frame(2, 8, 1, false, 9);
        assertEquals(ActionOutcomeState.UNKNOWN, start.reconcile(first, receipt(first, 9), eight, cursor, 3).state);
        assertEquals(ActionOutcomeState.UNKNOWN, start.reconcile(first, ok, frame(1, 8, 1, false, 9), cursor, 3).state);
        assertEquals(ActionOutcomeState.UNKNOWN, start.reconcile(first, ok, eight,
            SlotSnapshot.occupied(0, iron, 1), 3).state);
        assertEquals(ActionOutcomeState.UNKNOWN, start.reconcile(first, ok, frame(2, 8, 1, true, 9), cursor, 3).state);
        assertEquals(ActionOutcomeState.UNKNOWN, start.reconcile(second, ok, eight, cursor, 3).state);
    }

    @Test
    void playerOwnedCellsAreNeverClearedOrClaimed() {
        assertThrows(IllegalArgumentException.class, () -> WorktableFill.begin(recipe, window,
            frame(1, 8, 9, false, 9), cursor, begin().remaining, 2, 500));
    }
}
