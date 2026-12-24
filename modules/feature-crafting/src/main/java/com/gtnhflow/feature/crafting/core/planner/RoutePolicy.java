package com.gtnhflow.feature.crafting.core.planner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

import com.gtnhflow.api.publicapi.gate.CostComponent;
import com.gtnhflow.api.publicapi.gate.CostVector;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.feature.crafting.core.multiblock.MachineStation;

/** Immutable inputs for one search. A station's capabilities must all belong to that same station. */
public final class RoutePolicy {

    private final List<Recipe.Requirement> stations;
    private final Map<String, MachineStation> bound;
    private final Set<String> disabled;
    private final Map<Material, String> pins;
    private final Set<String> favorites;
    private final Map<String, Long> penalties;
    final Map<ItemKey, Long> toolDurability;

    public RoutePolicy(List<Recipe.Requirement> stations, Set<String> disabled, Map<Material, String> pins,
        Set<String> favorites, Map<String, Long> penalties, Map<ItemKey, Long> toolDurability) {
        this.stations = Collections.unmodifiableList(new ArrayList<>(stations));
        this.bound = Collections.emptyMap();
        this.stations.forEach(Objects::requireNonNull);
        this.disabled = Collections.unmodifiableSet(new HashSet<>(disabled));
        this.pins = Collections.unmodifiableMap(new LinkedHashMap<>(pins));
        this.favorites = Collections.unmodifiableSet(new HashSet<>(favorites));
        this.penalties = quantities(penalties);
        this.toolDurability = quantities(toolDurability);
    }

    private RoutePolicy(RoutePolicy source, Map<String, MachineStation> bound) {
        this.stations = Collections.emptyList();
        this.bound = Collections.unmodifiableMap(new LinkedHashMap<>(bound));
        this.disabled = source.disabled;
        this.pins = source.pins;
        this.favorites = source.favorites;
        this.penalties = source.penalties;
        this.toolDurability = source.toolDurability;
    }

    /** Explicit selection replaces the entire anonymous capability list. Never pool their capabilities. */
    public RoutePolicy withMachines(Map<String, MachineStation> selected) {
        if (selected.isEmpty()) throw new IllegalArgumentException("请先选择已绑定的机器");
        return new RoutePolicy(this, selected);
    }

    MachineStation station(Recipe recipe) {
        return bound.get(recipe.requirement.type);
    }

    static <K> Map<K, Long> quantities(Map<K, Long> input) {
        Map<K, Long> copy = new LinkedHashMap<>();
        input.forEach((key, value) -> {
            if (value < 0) throw new IllegalArgumentException("数量或成本不能为负");
            copy.put(Objects.requireNonNull(key), value);
        });
        return Collections.unmodifiableMap(copy);
    }

    List<String> rejections(Recipe recipe, Set<Material> path) {
        List<String> reasons = new ArrayList<>();
        Predicate<Recipe.Requirement> matches = station -> station.meets(recipe.requirement);
        if (recipe.needsMachineBinding || !bound.isEmpty()) {
            MachineStation station = station(recipe);
            if (station == null) reasons.add("尚未选择该工艺的绑定机器");
            else if (!station.accepts(recipe)) reasons.add("绑定设备的工艺条件或仓室类型不符 " + station.controller.position());
        } else if (stations.stream().noneMatch(matches)) reasons.add("缺少符合电压、炉温和超净间要求的设备");
        if (disabled.contains(recipe.id)) reasons.add("玩家已禁用此配方");
        if (recipe.recovery) reasons.add("成品回收拆解路线");
        if (!recipe.guaranteed) reasons.add("不能预支未确认的概率产物");
        for (Recipe.Input input : recipe.inputs) {
            input.carrier.ifPresent(c -> c.rejection(input.material.fluid().get(), input.quantity).ifPresent(reasons::add));
        }
        if (recipe.inputs.stream().anyMatch(input -> !input.tool && path.contains(input.material))) {
            reasons.add("配方循环依赖");
        }
        return reasons;
    }

    long penalty(Recipe recipe) {
        return penalties.getOrDefault(recipe.requirement.type, 0L);
    }

    CostVector cost(Recipe recipe, ReservationLedger before, ReservationLedger after, long produced) {
        int preference = recipe.id.equals(pins.get(recipe.output)) ? 0 : favorites.contains(recipe.id) ? 1 : 2;
        // Keep units separate at each tier. There is no mB-to-piece exchange rate.
        return new CostVector(Arrays.asList(
            new CostComponent("preference", "rank", preference),
            new CostComponent("shortage", "items", after.missingItems - before.missingItems),
            new CostComponent("shortage", "mB", after.missingFluid - before.missingFluid),
            new CostComponent("raw", "items/unit", (double) (after.rawItems - before.rawItems) / produced),
            new CostComponent("raw", "mB/unit", (double) (after.rawFluid - before.rawFluid) / produced),
            new CostComponent("effort", "points", after.effort - before.effort),
            new CostComponent("duration", "ticks", after.ticks - before.ticks)));
    }
}
