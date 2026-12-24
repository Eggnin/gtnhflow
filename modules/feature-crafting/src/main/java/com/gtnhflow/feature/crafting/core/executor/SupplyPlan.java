package com.gtnhflow.feature.crafting.core.executor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.HotbarState;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.BackpackDelivery;
import com.gtnhflow.api.publicapi.task.WithdrawalService;
import com.gtnhflow.feature.crafting.core.multiblock.MachineStation;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan;
import com.gtnhflow.feature.crafting.core.planner.CraftingPlanner;
import com.gtnhflow.feature.crafting.core.planner.Material;
import com.gtnhflow.feature.crafting.core.planner.Recipe;
import com.gtnhflow.feature.crafting.core.planner.RoutePolicy;
import com.gtnhflow.feature.crafting.core.singleblock.SolidSlots;

/** One bound device. Projected stacks describe the required handoff, not available inventory. */
public final class SupplyPlan {
    public final MachineOrderPlan order;
    public final List<SlotSnapshot> before;
    final List<Line> lines;
    final List<Split> splits;
    final Set<Integer> emptyAtPreview;

    static final class Split {
        final SlotSnapshot source;
        long remaining;

        Split(SlotSnapshot source) {
            this.source = source;
            remaining = source.count();
        }
    }

    public static final class Line {
        final StorageWithdrawalRequest request;
        final StoragePort port;
        final List<BackpackDelivery> targets;
        final List<SlotSnapshot> mergeable;

        public Line(StorageWithdrawalRequest request, StoragePort port, List<BackpackDelivery> targets) {
            this(request, port, targets, Collections.emptyList());
        }

        private Line(StorageWithdrawalRequest request, StoragePort port, List<BackpackDelivery> targets,
            List<SlotSnapshot> selected) {
            this.request = request;
            this.port = port;
            this.targets = Collections.unmodifiableList(new ArrayList<>(targets));
            List<SlotSnapshot> merges = new ArrayList<>();
            for (SlotSnapshot stack : selected) {
                if (stack.itemKey().filter(request.itemKey()::equals).isPresent()) merges.add(stack);
            }
            mergeable = Collections.unmodifiableList(merges);
        }

        boolean direct() {
            return port.kind() == StoragePort.Kind.DRAWER || port.kind() == StoragePort.Kind.AIMED_DRAWER;
        }
    }

    private SupplyPlan(MachineOrderPlan order, List<SlotSnapshot> before, List<Line> lines, List<Split> splits,
        List<SlotSnapshot> bag) {
        this.order = order;
        this.before = Collections.unmodifiableList(new ArrayList<>(before));
        this.lines = Collections.unmodifiableList(new ArrayList<>(lines));
        this.splits = Collections.unmodifiableList(new ArrayList<>(splits));
        Set<Integer> empty = new HashSet<>();
        for (SlotSnapshot slot : bag) if (slot.presence() == SlotPresence.EMPTY) empty.add(slot.slotIndex());
        emptyAtPreview = Collections.unmodifiableSet(empty);
    }

    public static SupplyPlan preview(CraftingPlanner planner, MachineStation station, Material product, long quantity,
        List<SlotSnapshot> bag, RoutePolicy policy, WorldPerception world, int budget) {
        if (quantity < 1 || bag.size() > 36) throw new IllegalArgumentException("数量或背包范围无效");
        Set<Integer> slots = new HashSet<>();
        for (SlotSnapshot stack : bag) {
            if (!stack.isKnown() || stack.slotIndex() >= 36 || !slots.add(stack.slotIndex())) {
                throw new IllegalArgumentException("背包格缺失或重复");
            }
        }
        SupplyPlan best = null;
        boolean tied = false;
        String reason = "这台机器没有匹配的普通固体配方";
        int left = budget;
        for (Recipe recipe : planner.variants(product)) {
            if (--left < 0) throw new IllegalStateException("候选超出预算，未完成所有路线检查");
            if (SolidSlots.rejection(recipe, station).isPresent()) continue;
            long batches = 1 + (quantity - 1) / recipe.yield;
            if (batches > 27 / recipe.inputs.size()) {
                reason = "本次用料超过背包可分配格数，请减少目标数量";
                continue;
            }
            left -= recipe.inputs.size();
            if (left < 0) throw new IllegalStateException("原料检查超出预算");
            SupplyPlan trial;
            try {
                trial = allocate(recipe, product, quantity, batches, bag, policy, world, budget);
            } catch (IllegalArgumentException rejected) {
                reason = rejected.getMessage();
                continue;
            }
            int compare = best == null ? -1 : trial.order.plan.root.selected.get().cost.get()
                .compareTo(best.order.plan.root.selected.get().cost.get());
            if (compare < 0) {
                best = trial;
                tied = false;
            } else if (compare == 0) tied = true;
        }
        if (best == null) throw new IllegalArgumentException(reason);
        if (tied) throw new IllegalArgumentException("有多条同分配方，请改用指定格预览");
        return best;
    }

    private static SupplyPlan allocate(Recipe recipe, Material product, long quantity, long batches,
        List<SlotSnapshot> bag, RoutePolicy policy, WorldPerception world, int budget) {
        List<Recipe.Input> inputs = new ArrayList<>();
        for (int i = 0; i < batches; i++) inputs.addAll(recipe.inputs);
        // Small demands first. Use the largest fitting authorized stack before assigning an empty slot.
        inputs.sort(Comparator.comparingLong(in -> in.quantity));
        List<SlotSnapshot> available = new ArrayList<>(bag);
        List<SlotSnapshot> before = new ArrayList<>();
        List<SlotSnapshot> required = new ArrayList<>();
        Map<ItemKey, List<BackpackDelivery>> deficits = new LinkedHashMap<>();
        Map<ResourceKey, Map<Material, Long>> stacks = new LinkedHashMap<>();
        for (Recipe.Input input : inputs) {
            ItemKey item = input.material.item().get();
            // Main inventory hosts every prepared stack. Hotbar contents may contribute only as exact donors.
            SlotSnapshot chosen = available.stream().filter(s -> s.slotIndex() >= 9)
                .filter(s -> s.presence() == SlotPresence.EMPTY || s.presence() == SlotPresence.OCCUPIED
                    && s.itemKey().filter(item::equals).isPresent() && s.count() <= input.quantity)
                .max(Comparator.comparingLong(SlotSnapshot::count))
                .orElseThrow(() -> new IllegalArgumentException("没有可用于整堆交接的空格或同类背包格"));
            available.remove(chosen);
            before.add(chosen);
            required.add(SlotSnapshot.occupied(chosen.slotIndex(), item, input.quantity));
            stacks.put(new ResourceKey("player", new DimensionId(0), "slot:" + chosen.slotIndex()),
                Collections.singletonMap(input.material, input.quantity));
            if (chosen.count() < input.quantity) {
                deficits.computeIfAbsent(item, ignored -> new ArrayList<>())
                    .add(new BackpackDelivery(chosen, input.quantity - chosen.count()));
            }
        }
        // Reserve any additional amounts from other authorized stacks before asking a store.
        List<Split> splits = new ArrayList<>();
        List<Line> lines = new ArrayList<>();
        deficits.forEach((item, destinations) -> {
            List<Split> donors = new ArrayList<>();
            for (SlotSnapshot slot : available) {
                if (slot.presence() == SlotPresence.OCCUPIED && slot.itemKey().filter(item::equals).isPresent()
                    && slot.count() <= 64) donors.add(new Split(slot));
            }
            donors.sort(Comparator.comparingInt(split -> split.source.slotIndex() < 9 ? 1 : 0));
            List<BackpackDelivery> deliveries = new ArrayList<>();
            for (BackpackDelivery target : destinations) {
                long left = target.quantity();
                for (Split donor : donors) {
                    if (left == 0) break;
                    if (donor.remaining == 0) continue;
                    if (donor.remaining == donor.source.count()) {
                        splits.add(donor);
                        before.add(donor.source);
                    }
                    long used = Math.min(left, donor.remaining);
                    donor.remaining -= used;
                    left -= used;
                }
                if (left > 0) deliveries.add(new BackpackDelivery(target.before(), left));
            }
            if (deliveries.isEmpty()) return;
            long missing = deliveries.stream().mapToLong(BackpackDelivery::quantity).sum();
            StorageWithdrawalRequest source = world.windowWithdrawalCandidates(item, missing, WithdrawalService.DISPLAY_AGE_MS)
                .stream().filter(r -> usable(world, r))
                .min(Comparator.comparingInt((StorageWithdrawalRequest r) -> world.storagePort(r.targetRef())
                    .get().kind() == StoragePort.Kind.HANDHELD ? 0 : 1)
                    .thenComparing(r -> r.targetRef().position().toString()))
                .orElseThrow(() -> new IllegalArgumentException("还需 " + item + " × " + missing + "，没有足量的已授权来源"));
            lines.add(new Line(source, world.storagePort(source.targetRef()).get(), deliveries, before));
        });
        // Finish all portable work before releasing the selected hand. Native receipts are reconciled last.
        lines.sort(Comparator.comparingInt(line -> line.port.kind() == StoragePort.Kind.HANDHELD ? 0 : line.direct() ? 2 : 1));
        CraftPlan plan = new CraftingPlanner(Collections.singletonList(recipe))
            .planWholeStacks(product, quantity, stacks, policy, budget);
        return new SupplyPlan(new MachineOrderPlan(plan, required, budget), before, lines, splits, bag);
    }

    private static boolean usable(WorldPerception world, StorageWithdrawalRequest request) {
        TargetRef target = request.targetRef();
        return request.stamp().telemetrySource() != TelemetrySource.CONTAINER_SYNC
            && supported(world, target) && world.evaluateSpatialAccess(target, AccessCapability.OPEN).allowed()
            && world.evaluateSpatialAccess(target, AccessCapability.EXTRACT).allowed();
    }

    public static boolean supported(WorldPerception world, TargetRef target) {
        StoragePort port = world.storagePort(target).orElse(null);
        if (port == null) return false;
        switch (port.kind()) {
            case CHEST:
            case LOCAL_CHEST:
            case OUTPUT:
            case TERMINAL:
            case HANDHELD:
            case DRAWER:
            case AIMED_DRAWER:
                return true;
            default:
                return false;
        }
    }

    /** Refresh the quantity only at the selected physical endpoint. Never silently switch stores. */
    static StorageWithdrawalRequest refresh(WorldPerception world, Line line) {
        StorageWithdrawalRequest original = line.request;
        return world.windowWithdrawalCandidates(original.itemKey(), original.quantity(), WithdrawalService.DISPLAY_AGE_MS)
            .stream().filter(r -> original.targetRef().equals(r.targetRef()) && usable(world, r)
                && world.storagePort(r.targetRef()).filter(line.port::equals).isPresent()
                && r.stamp().version() >= original.stamp().version()
                && r.stamp().capturedAtMonotonicNanos() >= original.stamp().capturedAtMonotonicNanos())
            .findFirst().orElseThrow(() -> new IllegalStateException("指定来源库存、权限或实例已变化，请重新预览"));
    }

    public void recheck(WorldPerception world) {
        for (Line line : lines) refresh(world, line);
        HotbarState hand = world.hotbar().orElse(null);
        if (hand != null && hand.empty() < 0) {
            throw new IllegalStateException("请在快捷栏留一个空格，模组不会移动现有物品来腾位");
        }
        if (hand != null && hand.selected() != hand.empty()
            && !world.evaluateSpatialAccess(order.plan.stages.get(0).station.get().controller,
                AccessCapability.SELECT_HOTBAR).allowed()) {
            throw new IllegalStateException("此处不能临时切换选中格，请先核对设备授权");
        }
    }

    public String describe() {
        List<String> parts = new ArrayList<>();
        for (SlotSnapshot stack : before) {
            long used = stack.count();
            for (Split split : splits) if (split.source.equals(stack)) used -= split.remaining;
            if (used > 0) parts.add("第 " + (stack.slotIndex() + 1) + " 格 " + stack.itemKey().get() + " × " + used);
        }
        for (Line line : lines) {
            String name = line.port.kind() == StoragePort.Kind.HANDHELD ? "无线终端"
                : (line.direct() ? "抽屉 " : "") + line.request.targetRef().position();
            parts.add("从 " + name + " 取 " + line.request.itemKey() + " × " + line.request.quantity());
        }
        return String.join("，", parts) + " → " + order.plan.root.material + " × " + order.expected + "（" + order.batchCount() + " 批）";
    }
}
