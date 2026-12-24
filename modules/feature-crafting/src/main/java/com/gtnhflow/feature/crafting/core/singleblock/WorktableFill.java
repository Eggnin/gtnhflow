package com.gtnhflow.feature.crafting.core.singleblock;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.feature.crafting.core.planner.Recipe;

/**
 * One exact worktable batch. The adapter supplies verified physical slots: result 0, grid 1-9,
 * inventory 10-45. Only a previously empty grid and explicitly reserved inventory slots qualify.
 * Like GTNHRTS CraftStationAction, filling never settles the output.
 */
public final class WorktableFill {

    private final Recipe recipe;
    private final ContainerSessionId window;
    private final ContainerInventorySnapshot baseline;
    private final long maxAgeMs;
    private final Set<ActionId> applied;
    public final Map<Integer, Integer> remaining;
    public final Map<Integer, Long> reserved;
    public final ActionOutcomeState state;
    public final String reason;

    private WorktableFill(Recipe recipe, ContainerSessionId window, ContainerInventorySnapshot baseline,
        long maxAgeMs, Map<Integer, Integer> remaining, Set<ActionId> applied, ActionOutcomeState state, String reason) {
        this.recipe = recipe;
        this.window = window;
        this.baseline = baseline;
        this.maxAgeMs = maxAgeMs;
        this.applied = Collections.unmodifiableSet(new HashSet<>(applied));
        this.remaining = Collections.unmodifiableMap(new LinkedHashMap<>(remaining));
        Map<Integer, Long> held = new LinkedHashMap<>();
        remaining.values().forEach(slot -> held.merge(slot, 1L, Long::sum));
        reserved = Collections.unmodifiableMap(held);
        this.state = state;
        this.reason = reason;
    }

    public static WorktableFill begin(Recipe recipe, ContainerSessionId window, ContainerInventorySnapshot sync,
        SlotSnapshot cursor, Map<Integer, Integer> gridToAuthorizedSource, long now, long maxAgeMs) {
        if (!validFrame(window, sync, cursor, now, maxAgeMs) || !recipe.guaranteed || recipe.recovery
            || recipe.output.isFluid() || gridToAuthorizedSource.isEmpty()) {
            throw new IllegalArgumentException("工作台配方、来源或同步不可核对");
        }
        for (int i = 0; i <= 9; i++) {
            if (!empty(sync.itemSlots().get(i))) throw new IllegalArgumentException("工作台已有物品，不能代为移动");
        }
        Map<ItemKey, Long> needed = new LinkedHashMap<>();
        for (Recipe.Input input : recipe.inputs) {
            if (input.tool || input.material.isFluid()) throw new IllegalArgumentException("此路径仅支持消耗型固体原料");
            needed.merge(input.material.item().get(), input.quantity, Math::addExact);
        }
        WorktableFill fill = new WorktableFill(recipe, window, sync, maxAgeMs, gridToAuthorizedSource,
            Collections.emptySet(), ActionOutcomeState.NOT_SENT, "等待填格");
        Map<ItemKey, Long> allocated = new LinkedHashMap<>();
        fill.remaining.forEach((grid, source) -> {
            if (grid < 1 || grid > 9 || source < 10 || source > 45) throw new IllegalArgumentException("槽位越界");
            SlotSnapshot slot = sync.itemSlots().get(source);
            if (slot.count() < fill.reserved.get(source)) throw new IllegalArgumentException("授权来源不足");
            allocated.merge(slot.itemKey().get(), 1L, Long::sum);
        });
        if (!needed.equals(allocated)) throw new IllegalArgumentException("授权原料与配方不匹配");
        return fill;
    }

    /** Compare every slot, including untouched sources. Never infer which cells changed from a count. */
    public WorktableFill reconcile(ActionId expected, ActionOutcome outcome, ContainerInventorySnapshot after,
        SlotSnapshot cursor, long now) {
        if (state == ActionOutcomeState.UNKNOWN || remaining.isEmpty()) return this;
        if (applied.contains(outcome.actionId())) return this;
        if (!outcome.actionId().equals(expected)) return unknown("填格回执身份不符");
        if (outcome.state() != ActionOutcomeState.CONFIRMED) {
            if (outcome.verifiedUnits() != 0) return unknown("未确认的填格回执含物品变化");
            return new WorktableFill(recipe, window, baseline, maxAgeMs, remaining, applied, outcome.state(), "填格尚未核实");
        }
        if (!outcome.containerSessionId().equals(Optional.of(window))
            || !outcome.affectedResources().contains(window.targetRef().resourceKey())
            || !validFrame(window, after, cursor, now, maxAgeMs) || after.stamp().version() <= baseline.stamp().version()
            || after.stamp().capturedAtMonotonicNanos() < baseline.stamp().capturedAtMonotonicNanos()
            || outcome.recordedAtMonotonicNanos() < baseline.stamp().capturedAtMonotonicNanos()
            || outcome.recordedAtMonotonicNanos() > now) return unknown("窗口、光标或同步无法核实");

        Map<Integer, Integer> left = new LinkedHashMap<>(remaining);
        Map<Integer, Integer> spent = new LinkedHashMap<>();
        for (int grid = 1; grid <= 9; grid++) {
            SlotSnapshot before = baseline.itemSlots().get(grid);
            SlotSnapshot actual = after.itemSlots().get(grid);
            if (before.equals(actual)) continue;
            Integer source = left.remove(grid);
            if (source == null || !empty(before) || actual.count() != 1
                || !actual.itemKey().equals(baseline.itemSlots().get(source).itemKey())) {
                return unknown("九格变化与预留不符");
            }
            spent.merge(source, 1, Integer::sum);
        }
        for (int source = 10; source <= 45; source++) {
            SlotSnapshot before = baseline.itemSlots().get(source);
            SlotSnapshot actual = after.itemSlots().get(source);
            long count = before.count() - spent.getOrDefault(source, 0);
            if (count != actual.count() || (count == 0 ? !empty(actual) : !before.itemKey().equals(actual.itemKey()))) {
                return unknown("背包来源扣减与填格不一致");
            }
        }
        long filled = remaining.size() - left.size();
        if (filled == 0 || filled != outcome.verifiedUnits()) return unknown("实测格数与回执不符");
        SlotSnapshot result = after.itemSlots().get(0);
        if (left.isEmpty() ? !recipe.output.item().equals(result.itemKey()) || recipe.yield != result.count()
            : !empty(result)) return unknown("结果槽与配方不符");
        Set<ActionId> settled = new HashSet<>(applied);
        settled.add(outcome.actionId());
        return new WorktableFill(recipe, window, after, maxAgeMs, left, settled, ActionOutcomeState.CONFIRMED,
            left.isEmpty() ? "已填格，尚未收取产物" : "只需补齐剩余格子");
    }

    private WorktableFill unknown(String reason) {
        return new WorktableFill(recipe, window, baseline, maxAgeMs, remaining, applied, ActionOutcomeState.UNKNOWN, reason);
    }

    private static boolean validFrame(ContainerSessionId window, ContainerInventorySnapshot sync,
        SlotSnapshot cursor, long now, long maxAgeMs) {
        if (sync == null || !window.targetRef().equals(sync.targetRef()) || !sync.slotOrderTrusted()
            || !empty(cursor) || sync.itemSlots().size() != 46 || !sync.fluidSlots().isEmpty()) return false;
        SnapshotStamp stamp = sync.stamp();
        if (maxAgeMs <= 0 || stamp.telemetrySource() != TelemetrySource.CONTAINER_SYNC
            || !stamp.sessionId().equals(window.targetRef().sessionId())
            || !stamp.dimensionId().equals(window.targetRef().dimensionId())
            || now < stamp.capturedAtMonotonicNanos() || now - stamp.capturedAtMonotonicNanos() < 0
            || stamp.freshnessMs(now) > maxAgeMs) return false;
        for (int i = 0; i < 46; i++) {
            SlotSnapshot slot = sync.itemSlots().get(i);
            if (slot.slotIndex() != i || !slot.isKnown() || slot.presence() == SlotPresence.ZERO_QUANTITY) return false;
        }
        return true;
    }

    private static boolean empty(SlotSnapshot slot) {
        return slot != null && slot.presence() == SlotPresence.EMPTY;
    }
}
