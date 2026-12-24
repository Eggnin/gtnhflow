package com.gtnhflow.feature.crafting.core.executor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.feature.crafting.core.multiblock.MachineStation;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan;
import com.gtnhflow.feature.crafting.core.planner.Recipe;
import com.gtnhflow.feature.crafting.core.singleblock.SolidSlots;

/**
 * Validate every whole-stack handoff before the first window opens. A future stack is
 * identified by its producing batch, never by a guessed player slot or an item name.
 */
public final class MachineOrderPlan {

    public final CraftPlan plan;
    public final List<SlotSnapshot> approved;
    public final long expected;
    final List<Batch> batches;
    final Set<ResourceKey> machines;

    public MachineOrderPlan(CraftPlan plan, List<SlotSnapshot> approved, int budget) {
        if (!plan.ready() || plan.stages.isEmpty()) throw new IllegalArgumentException(plan.root.explanation);
        this.plan = plan;
        this.approved = Collections.unmodifiableList(new ArrayList<>(approved));
        List<Stack> pool = new ArrayList<>();
        Set<Integer> slots = new HashSet<>();
        for (SlotSnapshot slot : this.approved) {
            if (slot.presence() != SlotPresence.OCCUPIED || slot.slotIndex() >= 36 || slot.count() > 64
                || !slots.add(slot.slotIndex())) throw new IllegalArgumentException("背包授权格无效或重复");
            pool.add(new Stack(slot.itemKey().get(), slot.count(), slot, -1));
        }
        List<Batch> steps = new ArrayList<>();
        Map<ResourceKey, TargetRef> targets = new HashMap<>();
        long total = 0;
        for (CraftPlan.Stage stage : plan.stages) {
            Recipe recipe = stage.recipe;
            MachineStation station = stage.station.orElseThrow(() -> new IllegalArgumentException("工序缺少设备绑定"));
            SolidSlots.rejection(recipe, station).ifPresent(reason -> { throw new IllegalArgumentException(reason); });
            TargetRef prior = targets.put(station.controller.resourceKey(), station.controller);
            if (prior != null && !prior.equals(station.controller)) {
                throw new IllegalArgumentException("不同机器共用同一资源，无法确认工序归属");
            }
            if (stage.batches < 1 || stage.batches > budget - (long) steps.size()) {
                throw new IllegalArgumentException("加工批次超出规划预算");
            }
            for (int b = 0; b < stage.batches; b++) {
                List<Stack> inputs = new ArrayList<>();
                for (Recipe.Input input : recipe.inputs) {
                    ItemKey item = input.material.item().get();
                    Stack match = pool.stream().filter(s -> s.item.equals(item) && s.count == input.quantity)
                        .findFirst().orElseThrow(() -> new IllegalArgumentException("第 " + (steps.size() + 1)
                            + " 批缺少整堆 " + item + " × " + input.quantity + "，不能拆堆或拼堆"));
                    pool.remove(match);
                    inputs.add(match);
                }
                Stack output = new Stack(recipe.output.item().get(), recipe.yield, null, steps.size());
                steps.add(new Batch(stage, inputs, output));
                pool.add(output);
                if (recipe.output.equals(plan.root.material)) total = Math.addExact(total, recipe.yield);
            }
        }
        if (pool.stream().anyMatch(stack -> stack.initial != null)) {
            throw new IllegalArgumentException("授权清单包含配方未用到的整堆，已取消开工");
        }
        if (total < plan.root.quantity) throw new IllegalArgumentException("计划产量不足");
        expected = total;
        batches = Collections.unmodifiableList(steps);
        machines = Collections.unmodifiableSet(targets.keySet());
    }

    public int batchCount() { return batches.size(); }

    static final class Batch {
        final CraftPlan.Stage stage;
        final List<Stack> inputs;
        final Stack output;

        Batch(CraftPlan.Stage stage, List<Stack> inputs, Stack output) {
            this.stage = stage;
            this.inputs = Collections.unmodifiableList(new ArrayList<>(inputs));
            this.output = output;
        }
    }

    static final class Stack {
        final ItemKey item;
        final long count;
        final SlotSnapshot initial;
        final int producedBy;

        Stack(ItemKey item, long count, SlotSnapshot initial, int producedBy) {
            this.item = item;
            this.count = count;
            this.initial = initial;
            this.producedBy = producedBy;
        }
    }
}
