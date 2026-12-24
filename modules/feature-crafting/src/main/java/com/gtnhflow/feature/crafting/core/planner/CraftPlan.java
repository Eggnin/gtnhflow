package com.gtnhflow.feature.crafting.core.planner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.publicapi.gate.CostVector;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.feature.crafting.core.multiblock.MachineStation;

/** Immutable explanation tree and the selected branch's serial work list. */
public final class CraftPlan {

    public enum Status {
        READY("备料计划已生成"),
        ESTIMATE("展示库存仅供估算，必须开窗复核"),
        SHORTAGE("原料或工具不足"),
        BLOCKED("没有符合条件的路线"),
        AMBIGUOUS("同分路线需要玩家选择"),
        TRUNCATED("规划预算耗尽，尚有未展开的分支");

        public final String message;

        Status(String message) {
            this.message = message;
        }
    }

    public final Demand root;
    public final List<Stage> stages;
    public final Map<Material, Long> missing;
    public final Map<ResourceKey, Map<Material, Long>> reservations;
    public final Map<ResourceKey, SnapshotStamp> evidence;

    CraftPlan(Demand root, ReservationLedger ledger, Map<ResourceKey, Map<Material, Long>> stock,
        Map<ResourceKey, SnapshotStamp> stamps) {
        this.stages = freeze(ledger.stages);
        this.missing = RoutePolicy.quantities(ledger.missing);
        this.reservations = allocate(ledger.reserved, stock);
        Map<ResourceKey, SnapshotStamp> used = new LinkedHashMap<>(stamps);
        used.keySet().retainAll(reservations.keySet());
        evidence = Collections.unmodifiableMap(used);
        boolean estimate = used.values().stream().anyMatch(s -> s.telemetrySource() != TelemetrySource.CONTAINER_SYNC);
        this.root = estimate && root.status == Status.READY
            ? new Demand(root.material, root.quantity, root.fromStock, root.fromSurplus, Status.ESTIMATE,
                root.candidates, root.selected.get(), Status.ESTIMATE.message)
            : root;
    }

    public boolean ready() {
        return root.status == Status.READY && missing.isEmpty();
    }

    // Trials operate on exact totals. Only the winning ledger allocates the canonical sources.
    private static Map<ResourceKey, Map<Material, Long>> allocate(Map<Material, Long> reserved,
        Map<ResourceKey, Map<Material, Long>> stock) {
        Map<Material, Long> remaining = new LinkedHashMap<>(reserved);
        // Avoid splitting a request across boxes when one source could supply the entire amount.
        Map<Material, ResourceKey> preferred = new LinkedHashMap<>();
        stock.forEach((source, quantities) -> quantities.forEach((key, have) -> {
            Long need = reserved.get(key);
            if (need == null || have < need) return;
            ResourceKey previous = preferred.get(key);
            if (previous == null || have < stock.get(previous).get(key)) preferred.put(key, source);
        }));
        Map<ResourceKey, Map<Material, Long>> result = new LinkedHashMap<>();
        stock.forEach((source, quantities) -> {
            Map<Material, Long> taken = new LinkedHashMap<>();
            quantities.forEach((key, have) -> {
                if (preferred.containsKey(key) && !source.equals(preferred.get(key))) return;
                long need = remaining.getOrDefault(key, 0L);
                long take = Math.min(have, need);
                if (take > 0) {
                    taken.put(key, take);
                    remaining.put(key, need - take);
                }
            });
            if (!taken.isEmpty()) result.put(source, Collections.unmodifiableMap(taken));
        });
        if (remaining.values().stream().anyMatch(n -> n != 0)) throw new IllegalStateException("预留超过已核实库存");
        return Collections.unmodifiableMap(result);
    }

    private static <T> List<T> freeze(List<T> list) {
        return Collections.unmodifiableList(new ArrayList<>(list));
    }

    public static final class Demand {
        public final Material material;
        public final long quantity;
        public final long fromStock;
        public final long fromSurplus;
        public final Status status;
        public final List<Route> candidates;
        public final Optional<Route> selected;
        public final String explanation;

        Demand(Material material, long quantity, long fromStock, long fromSurplus, Status status,
            List<Route> candidates, Route selected, String explanation) {
            this.material = material;
            this.quantity = quantity;
            this.fromStock = fromStock;
            this.fromSurplus = fromSurplus;
            this.status = status;
            this.candidates = freeze(candidates);
            this.selected = Optional.ofNullable(selected);
            this.explanation = explanation;
        }
    }

    public static final class Route {
        public final Recipe recipe;
        public final long batches;
        public final List<String> reasons;
        public final List<Demand> inputs;
        public final Optional<CostVector> cost;

        Route(Recipe recipe, long batches, List<String> reasons, List<Demand> inputs, CostVector cost) {
            this.recipe = recipe;
            this.batches = batches;
            this.reasons = freeze(reasons);
            this.inputs = freeze(inputs);
            this.cost = Optional.ofNullable(cost);
        }
    }

    public static final class Stage {
        public final Recipe recipe;
        public final long batches;
        public final Optional<MachineStation> station;

        Stage(Recipe recipe, long batches, MachineStation station) {
            this.recipe = recipe;
            this.batches = batches;
            this.station = Optional.ofNullable(station);
        }
    }
}
