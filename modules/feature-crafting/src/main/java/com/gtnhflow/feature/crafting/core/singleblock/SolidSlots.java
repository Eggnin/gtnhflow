package com.gtnhflow.feature.crafting.core.singleblock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Role;
import com.gtnhflow.feature.crafting.core.multiblock.MachineStation;
import com.gtnhflow.feature.crafting.core.planner.Recipe;

/** Backing inventory indices. A live window mapping is still required before use. */
public final class SolidSlots {

    public final List<Integer> inputs;
    public final int output;

    /** Shared by route scoring and the final physical batch check. */
    public static Optional<String> rejection(Recipe recipe, MachineStation station) {
        if (station == null || station.binding.machine.role != Role.SINGLE || !station.accepts(recipe)
            || !station.model.solidSlots.isPresent() || recipe.inputs.size() > station.model.solidSlots.get().inputs.size()) {
            return Optional.of("绑定单机缺少可核对的物品槽");
        }
        if (recipe.recovery || !recipe.guaranteed || recipe.output.isFluid() || recipe.yield > 64
            || recipe.inputs.stream().anyMatch(input -> input.tool || input.material.isFluid() || input.quantity > 64)) {
            return Optional.of("本次只支持确定产出的消耗型整堆固体配方");
        }
        return Optional.empty();
    }

    public SolidSlots(int start, int count, int output, int circuit, int special) {
        if (start < 0 || count < 1 || count > 36 || output < 0 || output == circuit || output == special) {
            throw new IllegalArgumentException("无法确认物品槽位布局");
        }
        List<Integer> indices = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int index = Math.addExact(start, i);
            if (index == circuit || index == special || index == output) throw new IllegalArgumentException("物品槽位重叠");
            indices.add(index);
        }
        this.inputs = Collections.unmodifiableList(indices);
        this.output = output;
    }
}
