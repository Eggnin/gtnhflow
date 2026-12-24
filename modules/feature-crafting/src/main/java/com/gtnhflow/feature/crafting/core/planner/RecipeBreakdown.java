package com.gtnhflow.feature.crafting.core.planner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

/**
 * Read-only catalog projection. It cannot be submitted as a plan, reserves nothing and never
 * chooses between competing routes. Only the existing machine preview may produce an order.
 */
public final class RecipeBreakdown {
    public final List<SlotSnapshot> nodes;
    public final List<Integer> parents;
    public final Map<Integer, Long> shortfalls;
    public final long maxFromKnownInputs, batches, ticks, power;
    public final String note;

    public static RecipeBreakdown browse(CraftingPlanner catalog, ItemKey target, long amount,
        Map<ItemKey, Long> stock) {
        if (amount < 1) throw new IllegalArgumentException("新增量必须为正数");
        Builder b = new Builder(catalog, stock);
        b.append(-1, target, amount);
        Recipe recipe = b.unique(target);
        if (recipe != null) {
            b.maximum = b.maximum(recipe);
            b.power = recipe.requirement.voltage;
            b.batches = 1 + (amount - 1) / recipe.yield;
            b.ticks = Math.multiplyExact(b.batches, recipe.ticks);
            b.expand(0, recipe, b.batches);
        } else if (b.note.isEmpty()) b.note = "未找到支持的确定性固体配方";
        return new RecipeBreakdown(b);
    }

    private RecipeBreakdown(Builder b) {
        nodes = Collections.unmodifiableList(b.nodes);
        parents = Collections.unmodifiableList(b.parents);
        shortfalls = Collections.unmodifiableMap(b.gaps);
        maxFromKnownInputs = b.maximum;
        batches = b.batches;
        ticks = b.ticks;
        power = b.power;
        note = b.note;
    }

    private static final class Builder {
        final CraftingPlanner catalog;
        final Map<ItemKey, Long> remaining;
        final List<SlotSnapshot> nodes = new ArrayList<>();
        final List<Integer> parents = new ArrayList<>();
        final Map<Integer, Long> gaps = new LinkedHashMap<>();
        final Set<ItemKey> path = new HashSet<>();
        long maximum, batches, ticks, power;
        int budget = 4096;
        String note = "";

        Builder(CraftingPlanner catalog, Map<ItemKey, Long> stock) {
            this.catalog = catalog;
            remaining = new HashMap<>(stock);
        }

        int append(int parent, ItemKey item, long count) {
            int index = nodes.size();
            nodes.add(SlotSnapshot.occupied(index, item, count));
            parents.add(parent);
            return index;
        }

        Recipe unique(ItemKey key) {
            Recipe found = null;
            for (Recipe row : catalog.variants(Material.item(key))) {
                if (--budget < 0) {
                    note = "候选过多，部分分支未展开";
                    return null;
                }
                if (row.recovery || !row.guaranteed || row.inputs.stream().anyMatch(
                    in -> in.tool || in.material.isFluid() || in.material.item().filter(path::contains).isPresent()
                        || in.material.equals(row.output))) continue;
                if (found != null) {
                    note = "存在多条路线，请对准已绑定设备预览";
                    return null;
                }
                found = row;
            }
            return found;
        }

        long maximum(Recipe row) {
            Map<ItemKey, Long> cost = new HashMap<>();
            for (Recipe.Input in : row.inputs) cost.merge(in.material.item().get(), in.quantity, Math::addExact);
            long maximum = Long.MAX_VALUE;
            for (Map.Entry<ItemKey, Long> in : cost.entrySet()) {
                maximum = Math.min(maximum, remaining.getOrDefault(in.getKey(), 0L) / in.getValue());
            }
            return Math.min(maximum, Long.MAX_VALUE / row.yield) * row.yield;
        }

        void expand(int parent, Recipe row, long runs) {
            if (path.size() >= 48) {
                note = "达到展开深度，部分分支未显示";
                return;
            }
            ItemKey output = row.output.item().get();
            path.add(output);
            int first = nodes.size();
            for (Recipe.Input input : row.inputs) {
                if (nodes.size() >= 512 || --budget < 0) {
                    note = "分支过多，关系图未完全展开";
                    break;
                }
                ItemKey key = input.material.item().get();
                long required = Math.multiplyExact(input.quantity, runs);
                long have = remaining.getOrDefault(key, 0L);
                long used = Math.min(required, have);
                remaining.put(key, have - used);
                int child = append(parent, key, required);
                long missing = required - used;
                if (missing == 0) continue;
                // The single-machine command needs the immediate inputs in hand. Subtrees explain
                // possible upstream sources only, never treating prospective outputs as inventory.
                gaps.put(child, missing);
            }
            // Allocate every sibling before looking at optional upstream steps. A potential
            // subroute must not consume stock needed directly at the selected station.
            int end = nodes.size();
            for (int child = first; child < end; child++) {
                Long missing = gaps.get(child);
                if (missing == null || budget < 1) continue;
                Recipe next = unique(nodes.get(child).itemKey().get());
                if (next != null) expand(child, next, 1 + (missing - 1) / next.yield);
            }
            path.remove(output);
        }
    }
}
