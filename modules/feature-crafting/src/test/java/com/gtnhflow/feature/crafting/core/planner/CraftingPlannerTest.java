package com.gtnhflow.feature.crafting.core.planner;

import static com.gtnhflow.feature.crafting.core.planner.CraftPlan.Status.AMBIGUOUS;
import static com.gtnhflow.feature.crafting.core.planner.CraftPlan.Status.BLOCKED;
import static com.gtnhflow.feature.crafting.core.planner.CraftPlan.Status.READY;
import static com.gtnhflow.feature.crafting.core.planner.CraftPlan.Status.SHORTAGE;
import static com.gtnhflow.feature.crafting.core.planner.CraftPlan.Status.TRUNCATED;
import static com.gtnhflow.feature.crafting.core.planner.Recipe.Input.consume;
import static com.gtnhflow.feature.crafting.core.planner.Recipe.Input.tool;
import static java.util.Arrays.asList;
import static java.util.Collections.emptyMap;
import static java.util.Collections.emptySet;
import static java.util.Collections.singleton;
import static java.util.Collections.singletonList;
import static java.util.Collections.singletonMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.feature.crafting.core.fluid.FluidCarrier;

class CraftingPlannerTest {

    private final ResourceKey box = new ResourceKey("container.chest", new DimensionId(0), "1,2,3");
    private final Material part = item("part"), a = item("a"), b = item("b"), raw = item("raw");
    private final Recipe.Requirement table = new Recipe.Requirement("table", 0, 0, false);
    private final RoutePolicy defaults = new RoutePolicy(singletonList(table), emptySet(), emptyMap(),
        emptySet(), emptyMap(), emptyMap());

    private static Material item(String id) {
        return Material.item(new ItemKey("test:" + id, 0));
    }

    private Recipe recipe(String id, Material output, long count, Recipe.Input... inputs) {
        return new Recipe(id, output, count, asList(inputs), table, 5, false, true);
    }

    private CraftPlan plan(long have, Recipe... recipes) {
        return new CraftingPlanner(asList(recipes)).plan(part, 1, singletonMap(box, singletonMap(raw, have)),
            defaults, 100);
    }

    @Test
    void twoBranchesShareEightAndReportOnlyFourMissing() {
        CraftPlan plan = plan(8, recipe("root", part, 1, consume(a, 1), consume(b, 1)),
            recipe("left", a, 1, consume(raw, 6)), recipe("right", b, 1, consume(raw, 6)));
        assertEquals(SHORTAGE, plan.root.status);
        assertEquals(singletonMap(raw, 4L), plan.missing);
        assertEquals(singletonMap(raw, 8L), plan.reservations.get(box));
        assertFalse(plan.ready());
        assertThrows(UnsupportedOperationException.class, () -> plan.reservations.get(box).clear());
        assertThrows(UnsupportedOperationException.class, () -> plan.stages.clear());
    }

    @Test
    void prefersAnExactSourceOverSplittingOrTakingAnOversizedStack() {
        Map<ResourceKey, Map<Material, Long>> sources = new LinkedHashMap<>();
        sources.put(new ResourceKey("container.chest", box.dimensionId(), "1,1,1"), singletonMap(raw, 4L));
        sources.put(new ResourceKey("container.chest", box.dimensionId(), "1,1,3"), singletonMap(raw, 9L));
        sources.put(box, singletonMap(raw, 6L));
        CraftPlan plan = new CraftingPlanner(singletonList(recipe("p", part, 1, consume(raw, 6))))
            .plan(part, 1, sources, defaults, 100);
        assertEquals(singletonMap(box, singletonMap(raw, 6L)), plan.reservations);
    }

    @Test
    void losingTrialRestoresToolsSurplusAndIntermediateStages() {
        ItemKey hammer = new ItemKey("test:hammer", 0);
        CraftPlan plan = plan(6, recipe("lose", part, 1, consume(a, 1), tool(hammer, 0), consume(b, 3)),
            recipe("win", part, 1, consume(a, 2)), recipe("sub", a, 3, consume(raw, 6)));
        assertTrue(plan.ready());
        assertEquals("win", plan.root.selected.get().recipe.id);
        assertEquals(2, plan.stages.size());
        assertEquals("sub", plan.stages.get(0).recipe.id);
        assertEquals(singletonMap(raw, 6L), plan.reservations.get(box));
        assertTrue(plan.missing.isEmpty());
    }

    @Test
    void additionalOutputAndBatchSurplusAreDistinctFromRealStock() {
        Map<Material, Long> stock = new LinkedHashMap<>();
        stock.put(part, 50L);
        stock.put(raw, 2L);
        CraftPlan plan = new CraftingPlanner(asList(recipe("root", part, 2, consume(a, 1), consume(a, 1)),
            recipe("sub", a, 4, consume(raw, 2)))).plan(part, 3, singletonMap(box, stock), defaults, 100);
        assertTrue(plan.ready());
        assertEquals(0, plan.root.fromStock);
        assertEquals(2, plan.root.selected.get().batches);
        assertEquals(2, plan.root.selected.get().inputs.get(1).fromSurplus);
        assertEquals(singletonMap(raw, 2L), plan.reservations.get(box));
    }

    @Test
    void equalHashDifferentTagMetaAndFluidRemainSeparate() {
        Material tagged = Material.item(new ItemKey("test:raw", 0, new NbtDigest("same", "a")));
        Material other = Material.item(new ItemKey("test:raw", 0, new NbtDigest("same", "b")));
        Material water = Material.fluid(new FluidKey("water", new NbtDigest("same", "a")));
        Map<Material, Long> stock = new LinkedHashMap<>();
        stock.put(other, 6L);
        stock.put(Material.item(new ItemKey("test:raw", 1)), 8L);
        stock.put(Material.fluid(new FluidKey("water")), 4000L);
        CraftPlan plan = new CraftingPlanner(singletonList(recipe("r", part, 1,
            consume(tagged, 2), consume(raw, 1), consume(water, 1000))))
            .plan(part, 1, singletonMap(box, stock), defaults, 100);
        assertEquals(3, plan.missing.size());
        assertEquals(3, plan.root.selected.get().cost.get().components().get(1).value());
        assertEquals(1000, plan.root.selected.get().cost.get().components().get(2).value());
        assertTrue(plan.reservations.isEmpty());
    }

    @Test
    void rejectsAncestorLoopButStillFindsForwardRoute() {
        CraftPlan result = plan(1, recipe("root", part, 1, consume(a, 1)),
            recipe("loop", a, 1, consume(part, 1)), recipe("forward", a, 1, consume(raw, 1)));
        assertTrue(result.ready());
        CraftPlan.Demand child = result.root.selected.get().inputs.get(0);
        assertEquals("forward", child.selected.get().recipe.id);
        assertTrue(child.candidates.get(0).reasons.contains("配方循环依赖"));
    }

    @Test
    void allHardReasonsSurvivePinAndCapabilitiesCannotBePooled() {
        Recipe.Requirement required = new Recipe.Requirement("oven", 32, 100, true);
        RoutePolicy policy = new RoutePolicy(asList(new Recipe.Requirement("oven", 8, 100, true),
            new Recipe.Requirement("oven", 32, 30, false)), singleton("bad"), singletonMap(part, "bad"),
            emptySet(), emptyMap(), emptyMap());
        Recipe bad = new Recipe("bad", part, 1, singletonList(consume(raw, 1)), required, 0, true, false);
        CraftPlan plan = new CraftingPlanner(singletonList(bad)).plan(part, 1, emptyMap(), policy, 100);
        assertEquals(BLOCKED, plan.root.status);
        assertEquals(4, plan.root.candidates.get(0).reasons.size());
        assertFalse(plan.root.candidates.get(0).cost.isPresent());
    }

    @Test
    void tiesHaveNoOrderDependentWinnerAndNoReservation() {
        CraftPlan plan = plan(1, recipe("first", part, 1, consume(raw, 1)),
            recipe("second", part, 1, consume(raw, 1)));
        assertEquals(AMBIGUOUS, plan.root.status);
        assertEquals(2, plan.root.candidates.size());
        assertFalse(plan.root.selected.isPresent());
        assertTrue(plan.reservations.isEmpty());
    }

    @Test
    void pinFavoriteAndExternalEffortTablePrecedeTime() {
        Recipe.Requirement mill = new Recipe.Requirement("mill", 8, 0, false);
        Recipe fast = new Recipe("fast", part, 1, singletonList(consume(raw, 1)), mill, 1, false, true);
        CraftingPlanner planner = new CraftingPlanner(asList(fast, recipe("slow", part, 1, consume(raw, 1))));
        for (int rank = 0; rank < 3; rank++) {
            RoutePolicy policy = new RoutePolicy(asList(mill, table), emptySet(),
                rank == 0 ? singletonMap(part, "slow") : emptyMap(), rank < 2 ? singleton("fast") : emptySet(),
                singletonMap("mill", 8L), emptyMap());
            CraftPlan plan = planner.plan(part, 1, emptyMap(), policy, 100);
            assertEquals(rank == 1 ? "fast" : "slow", plan.root.selected.get().recipe.id);
        }
    }

    @Test
    void budgetIsSharedAcrossTrialsAndDoesNotCertifyFirstHit() {
        CraftPlan plan = new CraftingPlanner(asList(recipe("first", part, 1, consume(raw, 1)),
            recipe("second", part, 1, consume(raw, 1))))
            .plan(part, 1, singletonMap(box, singletonMap(raw, 1L)), defaults, 2);
        assertEquals(TRUNCATED, plan.root.status);
        assertEquals(1, plan.root.candidates.size());
        assertTrue(plan.root.explanation.contains("剩余 1"));
        assertTrue(plan.reservations.isEmpty());
    }

    @Test
    void overflowDoesNotPoisonOtherCandidates() {
        CraftPlan plan = new CraftingPlanner(asList(recipe("overflow", part, 1, consume(raw, Long.MAX_VALUE)),
            recipe("ok", part, 1, consume(raw, 1))))
            .plan(part, 2, singletonMap(box, singletonMap(raw, 2L)), defaults, 100);
        assertTrue(plan.ready());
        assertEquals("ok", plan.root.selected.get().recipe.id);
        assertFalse(plan.root.candidates.get(0).reasons.isEmpty());
    }

    @Test
    void reservesExactWholeCellsAndDoesNotMakeMissingShells() {
        Material cell = Material.item(new ItemKey("IC2:itemFluidCell", 0));
        FluidKey fluid = new FluidKey("steam");
        Map<Material, Long> stock = new LinkedHashMap<>();
        stock.put(Material.fluid(fluid), 4000L);
        stock.put(cell, 1L);
        stock.put(raw, 20L);
        Recipe.Input carry = Recipe.Input.carry(fluid, 2000, new FluidCarrier(cell.item().get(), 1000, false));
        CraftPlan result = new CraftingPlanner(asList(recipe("main", part, 1, carry),
            recipe("forbidden-bootstrap", cell, 1, consume(raw, 1))))
            .plan(part, 2, singletonMap(box, stock), defaults, 100);
        assertEquals(SHORTAGE, result.root.status);
        assertEquals(singletonMap(cell, 3L), result.missing);
        assertEquals(1, result.stages.size());
        assertFalse(result.reservations.get(box).containsKey(raw));
        assertEquals(4000L, result.reservations.get(box).get(Material.fluid(fluid)));
    }

    @Test
    void noRoundingHalfCellsOrSubstitutingBottlesAndWaterBuckets() {
        FluidKey oil = new FluidKey("oil");
        FluidCarrier cell = new FluidCarrier(new ItemKey("IC2:itemFluidCell", 0), 1000, false);
        CraftPlan plan = plan(1, recipe("partial", part, 1, Recipe.Input.carry(oil, 1500, cell)));
        assertEquals(BLOCKED, plan.root.status);
        assertTrue(plan.root.candidates.get(0).reasons.get(0).contains("1500 mB"));
        FluidCarrier glass = new FluidCarrier(new ItemKey("minecraft:glass_bottle", 0), 1000, false);
        FluidCarrier bucket = new FluidCarrier(new ItemKey("minecraft:bucket", 0), 1000, true);
        assertTrue(glass.rejection(oil, 1000).get().contains("UNSUPPORTED_FLUID_CARRIER"));
        assertTrue(bucket.rejection(oil, 1000).isPresent());
        assertFalse(bucket.rejection(new FluidKey("water"), 1000).isPresent());
        assertTrue(new FluidCarrier(cell.empty, 500, false).rejection(oil, 1000).isPresent());
        assertTrue(new FluidCarrier(bucket.empty, 1000, false).rejection(new FluidKey("water"), 1000).isPresent());
    }

    @Test
    void serialStagesShareToolButWearAccumulatesAndTwoPositionsNeedTwo() {
        ItemKey hammer = raw.item().get();
        CraftingPlanner planner = new CraftingPlanner(asList(recipe("root", part, 1, consume(a, 1), tool(hammer, 2)),
            recipe("sub", a, 1, tool(hammer, 1))));
        for (long durability = 2; durability <= 3; durability++) {
            RoutePolicy policy = new RoutePolicy(singletonList(table), emptySet(), emptyMap(), emptySet(),
                emptyMap(), singletonMap(hammer, durability));
            CraftPlan result = planner.plan(part, 1, singletonMap(box, singletonMap(raw, 1L)), policy, 100);
            assertEquals(durability == 3 ? READY : BLOCKED, result.root.status);
        }
        CraftPlan two = plan(1, recipe("two", part, 1, tool(hammer, 0), tool(hammer, 0)));
        assertEquals(singletonMap(raw, 1L), two.missing);
    }
}
