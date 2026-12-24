package com.gtnhflow.feature.crafting.core.planner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.gtnhflow.api.publicapi.gate.CostVector;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.feature.crafting.core.fluid.FluidCarrier;
import com.gtnhflow.feature.crafting.core.multiblock.MachineStation;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan.Demand;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan.Route;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan.Status;
import com.gtnhflow.feature.crafting.core.singleblock.SolidSlots;

/** Indexed recipes and pure, bounded, additional-output planning. No live world references. */
public final class CraftingPlanner {

    private static final int MAX_DEPTH = 48;
    private final Map<Material, List<Recipe>> recipes = new HashMap<>();
    private final Map<String, List<Recipe>> byDevice = new HashMap<>();

    public CraftingPlanner(List<Recipe> variants) {
        Set<String> ids = new HashSet<>();
        for (Recipe recipe : variants) {
            if (!ids.add(recipe.id)) throw new IllegalArgumentException("配方标识重复");
            recipes.computeIfAbsent(recipe.output, ignored -> new ArrayList<>()).add(recipe);
            byDevice.computeIfAbsent(recipe.requirement.type, ignored -> new ArrayList<>()).add(recipe);
        }
    }

    /** Infer a single batch only when every input position matches a different chosen stack. */
    public Recipe uniqueBatch(MachineStation station, List<SlotSnapshot> selected) {
        Recipe match = null;
        String type = station.model.capability.get().type;
        for (Recipe recipe : byDevice.getOrDefault(type, Collections.emptyList())) {
            if (recipe.inputs.size() != selected.size() || SolidSlots.rejection(recipe, station).isPresent()) continue;
            List<SlotSnapshot> available = new ArrayList<>(selected);
            for (Recipe.Input input : recipe.inputs) {
                SlotSnapshot stack = available.stream().filter(s -> s.count() == input.quantity
                    && s.itemKey().equals(input.material.item())).findFirst().orElse(null);
                if (stack == null) break;
                available.remove(stack);
            }
            if (!available.isEmpty()) continue;
            if (match != null) throw new IllegalArgumentException("同一组物品对应多条配方，无法唯一确认产物");
            match = recipe;
        }
        if (match == null) throw new IllegalArgumentException("未匹配单批配方，请核对设备和各格的物品及数量");
        return match;
    }

    /** Candidates for one exact output. The caller still checks the selected station and stock. */
    public List<Recipe> variants(Material output) {
        return Collections.unmodifiableList(recipes.getOrDefault(output, Collections.emptyList()));
    }

    /** Sources must be independent, already deduplicated, authorized snapshots from the same session. */
    public CraftPlan plan(Material target, long quantity, Map<ResourceKey, Map<Material, Long>> sources,
        RoutePolicy policy, int budget) {
        return plan(target, quantity, sources, policy, budget, Collections.emptyMap());
    }

    public CraftPlan plan(Material target, long quantity, Map<ResourceKey, Map<Material, Long>> sources,
        RoutePolicy policy, int budget, Map<ResourceKey, SnapshotStamp> stamps) {
        return plan(target, quantity, sources, policy, budget, stamps, false);
    }

    /** Selected player slots only. Every downstream input must accept one complete upstream stack. */
    public CraftPlan planWholeStacks(Material target, long quantity, Map<ResourceKey, Map<Material, Long>> sources,
        RoutePolicy policy, int budget) {
        if (sources.isEmpty() || sources.size() > 36 || sources.values().stream().anyMatch(stack -> stack.size() != 1)) {
            throw new IllegalArgumentException("每个授权背包格必须对应一堆物品");
        }
        return plan(target, quantity, sources, policy, budget, Collections.emptyMap(), true);
    }

    private CraftPlan plan(Material target, long quantity, Map<ResourceKey, Map<Material, Long>> sources,
        RoutePolicy policy, int budget, Map<ResourceKey, SnapshotStamp> stamps, boolean wholeStacks) {
        Objects.requireNonNull(target);
        if (quantity < 1 || budget < 1) throw new IllegalArgumentException("目标数量和预算必须为正");
        Map<ResourceKey, Map<Material, Long>> stock = new LinkedHashMap<>();
        sources.forEach((key, counts) -> stock.put(Objects.requireNonNull(key), RoutePolicy.quantities(counts)));
        ReservationLedger ledger = new ReservationLedger(stock);
        Demand root = new Search(policy, budget, wholeStacks ? stock : null).expand(target, quantity, ledger, 0);
        return new CraftPlan(root, ledger, stock, stamps);
    }

    private final class Search {
        private final RoutePolicy policy;
        private final Map<ResourceKey, Map<Material, Long>> wholeStacks;
        private final Set<Material> path = new HashSet<>();
        private int remaining;

        Search(RoutePolicy policy, int budget, Map<ResourceKey, Map<Material, Long>> wholeStacks) {
            this.policy = Objects.requireNonNull(policy);
            this.wholeStacks = wholeStacks;
            remaining = budget;
        }

        Demand expand(Material key, long quantity, ReservationLedger ledger, long unit) {
            boolean root = path.isEmpty();
            long surplus = root || wholeStacks != null ? 0 : ledger.takeSurplus(key, quantity);
            long stock = root ? 0 : wholeStacks != null
                ? ledger.takeWholeStacks(wholeStacks, key, quantity, unit) : ledger.takeStock(key, quantity - surplus);
            long need = quantity - stock - surplus;
            ledger.raw(key, stock);
            List<Route> routes = new ArrayList<>();
            if (need == 0) return new Demand(key, quantity, stock, surplus, Status.READY, routes, null, "库存或余量足够");
            boolean stockOnly = !root && key.item().filter(FluidCarrier::isEmptyCell).isPresent();
            List<Recipe> choices = stockOnly ? Collections.emptyList() : recipes.getOrDefault(key, Collections.emptyList());
            if (choices.isEmpty()) {
                if (!root) {
                    ledger.shortage(key, need);
                    ledger.raw(key, need);
                }
                return new Demand(key, quantity, stock, surplus, root ? Status.BLOCKED : Status.SHORTAGE,
                    routes, null, root ? "未找到目标配方" : "缺少 " + need + (key.isFluid() ? " mB" : " 件"));
            }
            if (path.size() >= MAX_DEPTH) {
                return new Demand(key, quantity, stock, surplus, Status.TRUNCATED, routes, null, "超过最大递归深度");
            }
            path.add(key);
            try {
                ReservationLedger best = null;
                Route selected = null;
                boolean tied = false;
                boolean unresolvedChild = false;
                for (Recipe recipe : choices) {
                    if (remaining-- <= 0) {
                        return new Demand(key, quantity, stock, surplus, Status.TRUNCATED, routes, null,
                            "候选尚未展开，剩余 " + (choices.size() - routes.size()) + " 条");
                    }
                    // The positive ceiling division from GTNHRTS RecipeSearch.batchesFor avoids addition overflow.
                    long batches = 1 + (need - 1) / recipe.yield;
                    List<String> reasons = policy.rejections(recipe, path);
                    if (wholeStacks != null) {
                        SolidSlots.rejection(recipe, policy.station(recipe)).ifPresent(reasons::add);
                        if (!root && recipe.yield != unit) {
                            reasons.add("每批产出 " + recipe.yield + " 件，下游每格需要 " + unit + " 件，不能拆堆或拼堆");
                        }
                    }
                    List<Demand> inputs = new ArrayList<>();
                    ReservationLedger trial = ledger.fork();
                    CostVector score = null;
                    if (reasons.isEmpty()) {
                        try {
                            Status status = inputs(recipe, batches, trial, inputs);
                            if (status == Status.TRUNCATED) {
                                reasons.add("原料分支未展开完毕");
                                routes.add(new Route(recipe, batches, reasons, inputs, null));
                                return new Demand(key, quantity, stock, surplus, status, routes, null,
                                    "原料分支或后续候选未展开");
                            }
                            if (status == Status.AMBIGUOUS) {
                                unresolvedChild = true;
                                reasons.add("需要先选择原料路线");
                            } else if (status == Status.BLOCKED) {
                                Demand blocked = inputs.get(inputs.size() - 1);
                                reasons.add(wholeStacks == null ? "原料路线未通过硬条件"
                                    : blocked.material + " 缺少可执行路线，" + blocked.explanation);
                            } else if (wholeStacks != null && trial.missingItems > ledger.missingItems) {
                                reasons.add("缺少符合每批用量的授权整堆，不能拆堆或拼堆");
                            } else if (wholeStacks != null && root && trial.wholeSlotCount() != wholeStacks.size()) {
                                reasons.add("授权清单包含配方未用到的整堆");
                            } else {
                                long produced = Math.multiplyExact(batches, recipe.yield);
                                if (produced > need) trial.surplus.merge(key, produced - need, Math::addExact);
                                trial.stages.add(new CraftPlan.Stage(recipe, batches, policy.station(recipe)));
                                trial.effort = Math.addExact(trial.effort, policy.penalty(recipe));
                                trial.ticks = Math.addExact(trial.ticks, Math.multiplyExact(recipe.ticks, batches));
                                score = policy.cost(recipe, ledger, trial, produced);
                            }
                        } catch (ArithmeticException overflow) {
                            reasons.add("批次、用量或成本超出可表示范围");
                        }
                    }
                    Route route = new Route(recipe, batches, reasons, inputs, score);
                    routes.add(route);
                    if (score == null) continue;
                    int cmp = selected == null ? -1 : score.compareTo(selected.cost.get());
                    if (cmp < 0) {
                        best = trial;
                        selected = route;
                        tied = false;
                    } else if (cmp == 0) {
                        tied = true;
                    }
                }
                if (tied || (selected == null && unresolvedChild)) {
                    return new Demand(key, quantity, stock, surplus, Status.AMBIGUOUS, routes, null,
                        Status.AMBIGUOUS.message);
                }
                if (selected == null) {
                    String why = Status.BLOCKED.message;
                    if (wholeStacks != null && !routes.isEmpty()) {
                        Route example = routes.get(0);
                        why = "配方 " + example.recipe.id + " 未通过检查，" + String.join("，", example.reasons);
                    }
                    return new Demand(key, quantity, stock, surplus, Status.BLOCKED, routes, null, why);
                }
                Status status = best.missingItems > ledger.missingItems || best.missingFluid > ledger.missingFluid
                    ? Status.SHORTAGE : Status.READY;
                ledger.adopt(best);
                return new Demand(key, quantity, stock, surplus, status, routes, selected, status.message);
            } finally {
                path.remove(key);
            }
        }

        private Status inputs(Recipe recipe, long batches, ReservationLedger trial, List<Demand> inputs) {
            Map<Material, Integer> positions = new HashMap<>();
            for (Recipe.Input input : recipe.inputs) {
                if (remaining-- <= 0) return Status.TRUNCATED;
                Demand child;
                if (input.tool) {
                    int index = positions.merge(input.material, 1, Integer::sum) - 1;
                    Status status = trial.tool(input, index, batches, policy);
                    String reason = status == Status.BLOCKED ? "工具耐久不足或未经核实" : status.message;
                    child = new Demand(input.material, 1, status == Status.SHORTAGE ? 0 : 1, 0,
                        status, Collections.emptyList(), null, reason);
                } else {
                    long amount = Math.multiplyExact(input.quantity, batches);
                    if (input.carrier.isPresent()) {
                        // Never assume shells return from an unconfirmed stage. Never synthesize missing shells.
                        Material empty = Material.item(input.carrier.get().empty);
                        long required = amount / FluidCarrier.UNIT_MB;
                        long held = trial.takeStock(empty, required);
                        long deficit = required - held;
                        if (deficit > 0) trial.shortage(empty, deficit);
                        inputs.add(new Demand(empty, required, held, 0, deficit == 0 ? Status.READY : Status.SHORTAGE,
                            Collections.emptyList(), null, deficit == 0 ? "已预留空载体" : "还缺 " + deficit + " 个空载体"));
                    }
                    child = expand(input.material, amount, trial, input.quantity);
                }
                inputs.add(child);
                if (child.status != Status.READY && child.status != Status.SHORTAGE) return child.status;
            }
            return Status.READY;
        }
    }
}
