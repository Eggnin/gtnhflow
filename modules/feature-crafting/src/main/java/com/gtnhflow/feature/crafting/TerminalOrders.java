package com.gtnhflow.feature.crafting;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.feature.crafting.core.executor.MachineOrderPlan;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan;
import com.gtnhflow.feature.crafting.core.planner.Material;
import com.gtnhflow.feature.crafting.core.planner.Recipe;
import com.gtnhflow.feature.crafting.core.planner.RecipeBreakdown;
import com.gtnhflow.feature.crafting.ui.CraftingPage;

/** Owns one preview by identity. A newer preview from any entry point invalidates this confirmation. */
final class TerminalOrders implements CraftingPage.Orders {
    private final CraftingPlugin plugin;
    private final Supplier<Optional<TargetRef>> pointed;
    private final Supplier<List<SlotSnapshot>> inventory;
    private final LongSupplier clock;
    private TargetRef machine;
    private MachineOrderPlan draft;
    private List<SlotSnapshot> reserved;

    TerminalOrders(CraftingPlugin plugin, Supplier<Optional<TargetRef>> pointed,
        Supplier<List<SlotSnapshot>> inventory, LongSupplier clock) {
        this.plugin = plugin;
        this.pointed = pointed;
        this.inventory = inventory;
        this.clock = clock;
    }

    @Override public Map<ItemKey, Long> stock() { return plugin.displayStock(); }

    @Override public RecipeBreakdown inspect(ItemKey target, long amount, List<SlotSnapshot> permitted,
        Map<ItemKey, Long> stock) {
        Map<ItemKey, Long> counts = new LinkedHashMap<>(stock);
        for (SlotSnapshot row : permitted) {
            if (row.count() > 0) row.itemKey().ifPresent(key -> counts.merge(key, row.count(), Math::addExact));
        }
        return RecipeBreakdown.browse(plugin.catalogForDisplay(), target, amount, counts);
    }

    @Override public CraftingPage.Review preview(ItemKey product, long amount, List<SlotSnapshot> selection) {
        discard();
        machine = pointed.get().orElseThrow(() -> new IllegalArgumentException("请先对准已绑定的单机"));
        if (!inventory.get().containsAll(selection)) throw new IllegalStateException("背包已变化，请刷新");
        List<String> lines = new ArrayList<>();
        lines.add("设备  " + machine.position());
        if (product == null) {
            String result = plugin.previewAt(machine, selection, clock.getAsLong());
            reserved = selection;
            for (SlotSnapshot stack : selection) {
                lines.add("第 " + (stack.slotIndex() + 1) + " 格  " + stack.itemKey().get() + " × " + stack.count());
            }
            lines.add("预计产出  " + result);
        } else {
            lines.add("目标新增  " + amount + " 件");
            lines.add(plugin.previewSupplied(machine, Material.item(product), amount, selection, clock.getAsLong()));
            reserved = plugin.reservedBeforePickup();
        }
        draft = plugin.pendingOrder();
        CraftPlan.Stage stage = draft.plan.stages.get(0);
        lines.add("配方功率 " + stage.recipe.requirement.voltage + " EU/t · 基础耗时 "
            + Math.multiplyExact(stage.recipe.ticks, stage.batches) + " tick");
        lines.add("保留一个空快捷栏格，核对后再开工。");
        List<SlotSnapshot> inputs = new ArrayList<>();
        for (Recipe.Input input : stage.recipe.inputs) {
            inputs.add(SlotSnapshot.occupied(inputs.size(), input.material.item().get(),
                Math.multiplyExact(stage.batches, input.quantity)));
        }
        return new CraftingPage.Review(lines, SlotSnapshot.occupied(0, stage.recipe.output.item().get(),
            draft.expected), inputs);
    }

    @Override public TaskSnapshot confirm() {
        try {
            if (draft == null || plugin.pendingOrder() != draft || !pointed.get().filter(machine::equals).isPresent()
                || !inventory.get().containsAll(reserved)) {
                throw new IllegalStateException("预览、设备或背包已变化，请重新核对");
            }
            return plugin.startAt(machine, clock.getAsLong());
        } finally {
            discard();
        }
    }

    @Override public void discard() {
        if (draft != null) plugin.discardOrder(draft);
        draft = null;
        machine = null;
        reserved = null;
    }
}
