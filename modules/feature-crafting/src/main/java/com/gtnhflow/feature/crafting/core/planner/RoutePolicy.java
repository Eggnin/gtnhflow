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

/** Immutable inputs for one search. A station's capabilities must all belong to that same station. */
public final class RoutePolicy {

    private final List<Recipe.Requirement> stations;
    private final Set<String> disabled;
    private final Map<Material, String> pins;
    private final Set<String> favorites;
    private final Map<String, Long> penalties;
    final Map<ItemKey, Long> toolDurability;

    public RoutePolicy(List<Recipe.Requirement> stations, Set<String> disabled, Map<Material, String> pins,
        Set<String> favorites, Map<String, Long> penalties, Map<ItemKey, Long> toolDurability) {
        this.stations = Collections.unmodifiableList(new ArrayList<>(stations));
        this.stations.forEach(Objects::requireNonNull);
        this.disabled = Collections.unmodifiableSet(new HashSet<>(disabled));
        this.pins = Collections.unmodifiableMap(new LinkedHashMap<>(pins));
        this.favorites = Collections.unmodifiableSet(new HashSet<>(favorites));
        this.penalties = quantities(penalties);
        this.toolDurability = quantities(toolDurability);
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
        if (stations.stream().noneMatch(matches)) reasons.add("缺少符合电压、炉温和超净间要求的设备");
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
