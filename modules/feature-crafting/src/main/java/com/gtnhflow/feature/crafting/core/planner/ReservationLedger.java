package com.gtnhflow.feature.crafting.core.planner;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gtnhflow.api.publicapi.id.ResourceKey;

/**
 * Adapted from GTNHRTS RecipeSearch.Snapshot and JobReservations. Each trial owns only the
 * changed demand, tool wear, guaranteed surplus and stages. The immutable starting stock is shared.
 */
final class ReservationLedger {

    private final Map<Material, Long> initial;
    private final Set<ResourceKey> wholeSlots = new HashSet<>();
    final Map<Material, Long> reserved = new LinkedHashMap<>();
    final Map<Material, Long> missing = new LinkedHashMap<>();
    final Map<Material, Long> surplus = new HashMap<>();
    final List<CraftPlan.Stage> stages = new ArrayList<>();
    private final Map<Material, Integer> toolsHeld = new HashMap<>();
    private final Map<Material, List<Long>> wear = new HashMap<>();
    long missingItems, missingFluid, rawItems, rawFluid, effort, ticks;

    ReservationLedger(Map<ResourceKey, Map<Material, Long>> stock) {
        initial = new HashMap<>();
        stock.values().forEach(source -> source.forEach((key, n) -> initial.merge(key, n, Math::addExact)));
    }

    private ReservationLedger(ReservationLedger before) {
        initial = before.initial;
        adopt(before);
    }

    ReservationLedger fork() {
        return new ReservationLedger(this);
    }

    void adopt(ReservationLedger trial) {
        wholeSlots.clear();
        wholeSlots.addAll(trial.wholeSlots);
        reserved.clear();
        reserved.putAll(trial.reserved);
        missing.clear();
        missing.putAll(trial.missing);
        surplus.clear();
        surplus.putAll(trial.surplus);
        stages.clear();
        stages.addAll(trial.stages);
        toolsHeld.clear();
        toolsHeld.putAll(trial.toolsHeld);
        wear.clear();
        trial.wear.forEach((key, uses) -> wear.put(key, new ArrayList<>(uses)));
        missingItems = trial.missingItems;
        missingFluid = trial.missingFluid;
        rawItems = trial.rawItems;
        rawFluid = trial.rawFluid;
        effort = trial.effort;
        ticks = trial.ticks;
    }

    long takeStock(Material key, long need) {
        long have = initial.getOrDefault(key, 0L) - reserved.getOrDefault(key, 0L);
        long take = Math.min(need, have);
        if (take > 0) reserved.merge(key, take, Math::addExact);
        return take;
    }

    /** Machine orders have one authorized physical stack per source. A losing trial gives its slots back. */
    long takeWholeStacks(Map<ResourceKey, Map<Material, Long>> sources, Material key, long need, long unit) {
        long taken = 0;
        for (Map.Entry<ResourceKey, Map<Material, Long>> source : sources.entrySet()) {
            if (taken == need) break;
            if (source.getValue().getOrDefault(key, 0L) == unit && wholeSlots.add(source.getKey())) {
                taken = Math.addExact(taken, unit);
            }
        }
        if (taken > 0) reserved.merge(key, taken, Math::addExact);
        return taken;
    }

    int wholeSlotCount() { return wholeSlots.size(); }

    long takeSurplus(Material key, long need) {
        long have = surplus.getOrDefault(key, 0L);
        long take = Math.min(need, have);
        if (take > 0) surplus.put(key, have - take);
        return take;
    }

    void shortage(Material key, long count) {
        missing.merge(key, count, Math::addExact);
        if (key.isFluid()) missingFluid = Math.addExact(missingFluid, count);
        else missingItems = Math.addExact(missingItems, count);
    }

    void raw(Material key, long count) {
        if (key.isFluid()) rawFluid = Math.addExact(rawFluid, count);
        else rawItems = Math.addExact(rawItems, count);
    }

    // Stages are strictly serial. Each distinct position in a stage holds one physical tool.
    CraftPlan.Status tool(Recipe.Input input, int position, long batches, RoutePolicy policy) {
        Material key = input.material;
        int held = toolsHeld.getOrDefault(key, 0);
        if (held <= position) {
            toolsHeld.put(key, position + 1);
            if (takeStock(key, 1) == 0) shortage(key, 1);
        }
        List<Long> uses = wear.computeIfAbsent(key, ignored -> new ArrayList<>());
        if (uses.size() == position) uses.add(0L);
        long totalWear = Math.addExact(uses.get(position), Math.multiplyExact(batches, input.wearPerBatch));
        uses.set(position, totalWear);
        if (totalWear > policy.toolDurability.getOrDefault(key.item().get(), 0L)) return CraftPlan.Status.BLOCKED;
        return missing.containsKey(key) ? CraftPlan.Status.SHORTAGE : CraftPlan.Status.READY;
    }
}
