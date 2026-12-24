package com.gtnhflow.feature.crafting.core.planner;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.model.ItemKey;

final class RecipeBreakdownTest {
    private final ItemKey part = new ItemKey("test:part", 0);
    private final ItemKey raw = new ItemKey("test:raw", 0);
    private final ItemKey output = new ItemKey("test:out", 1);
    private final Recipe.Requirement power = new Recipe.Requirement("single", 32, 0, false);
    private final Recipe step = Recipe.machine("step", Material.item(part), 2,
        Collections.singletonList(Recipe.Input.consume(Material.item(raw), 4)), power, 60, false, true);
    private final Recipe finish = Recipe.machine("end", Material.item(output), 2, Arrays.asList(
        Recipe.Input.consume(Material.item(part), 2), Recipe.Input.consume(Material.item(raw), 1)), power, 30, false, true);

    @Test void directInputsHavePriorityAndTheCatalogNeverInventsInventory() {
        Map<ItemKey, Long> stock = new HashMap<>();
        stock.put(part, 2L);
        stock.put(raw, 4L);
        stock.put(new ItemKey("test:part", 1), 100L);
        RecipeBreakdown result = RecipeBreakdown.browse(new CraftingPlanner(Arrays.asList(step, finish)), output, 5, stock);
        assertEquals(Arrays.asList(-1, 0, 0, 1), result.parents);
        assertEquals(3, result.batches);
        assertEquals(90, result.ticks);
        assertEquals(32, result.power);
        assertEquals(2, result.maxFromKnownInputs);
        assertEquals(4L, result.shortfalls.get(1));
        assertEquals(7L, result.shortfalls.get(3));
        assertFalse(result.shortfalls.containsKey(2));
        assertEquals(4L, stock.get(raw));
        assertThrows(UnsupportedOperationException.class, result.nodes::clear);
        assertThrows(UnsupportedOperationException.class, result.shortfalls::clear);
    }

    @Test void competingRoutesCyclesAndUnsupportedYieldsNeverProduceAnAutomaticChoice() {
        Recipe second = Recipe.machine("other", Material.item(output), 3, finish.inputs, power, 1, false, true);
        RecipeBreakdown tied = RecipeBreakdown.browse(new CraftingPlanner(Arrays.asList(second, finish)), output, 1,
            Collections.emptyMap());
        assertEquals(1, tied.nodes.size());
        assertTrue(tied.note.contains("多条"));
        Recipe cycle = Recipe.machine("cycle", Material.item(raw), 1,
            Collections.singletonList(Recipe.Input.consume(Material.item(output), 1)), power, 1, false, true);
        Recipe chance = Recipe.machine("chance", Material.item(part), 1, step.inputs, power, 1, false, false);
        RecipeBreakdown limited = RecipeBreakdown.browse(new CraftingPlanner(Arrays.asList(cycle, chance, finish)),
            output, 2, Collections.emptyMap());
        assertEquals(3, limited.nodes.size());
        assertEquals(2, limited.shortfalls.size());
    }

    @Test void repeatedInputsShareOneBudgetAndLargeNumbersDoNotWrap() {
        Recipe two = Recipe.machine("two", Material.item(output), 1, Arrays.asList(
            Recipe.Input.consume(Material.item(part), 6), Recipe.Input.consume(Material.item(part), 6)), power, 30, false, true);
        CraftingPlanner planner = new CraftingPlanner(Collections.singletonList(two));
        RecipeBreakdown r = RecipeBreakdown.browse(planner, output, 1, Collections.singletonMap(part, 8L));
        assertEquals(0, r.maxFromKnownInputs);
        assertEquals(Collections.singletonMap(2, 4L), r.shortfalls);
        assertThrows(ArithmeticException.class, () -> RecipeBreakdown.browse(planner, output, Long.MAX_VALUE,
            Collections.emptyMap()));
    }
}
