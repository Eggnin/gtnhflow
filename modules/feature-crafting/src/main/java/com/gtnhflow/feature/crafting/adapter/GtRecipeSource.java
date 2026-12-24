package com.gtnhflow.feature.crafting.adapter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.minecraft.item.ItemStack;
import net.minecraftforge.oredict.OreDictionary;

import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsReporter;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.feature.crafting.core.planner.CraftingPlanner;
import com.gtnhflow.feature.crafting.core.planner.Material;
import com.gtnhflow.feature.crafting.core.planner.Recipe;

import cpw.mods.fml.common.registry.GameData;
import gregtech.api.recipe.RecipeMap;
import gregtech.api.recipe.RecipeMaps;
import gregtech.api.util.GTRecipe;
import gregtech.api.util.GTRecipeConstants;

/** Construct and read on the client thread after recipe registration. Never retain game stacks. */
public final class GtRecipeSource {

    private final Thread clientThread = Thread.currentThread();

    public Optional<CraftingPlanner> snapshot(int scanBudget, DiagnosticsReporter diagnostics) {
        if (Thread.currentThread() != clientThread) throw new IllegalStateException("只能在客户端主线程读取配方");
        if (scanBudget < 1) throw new IllegalArgumentException("配方扫描预算必须为正");
        Scan scan = new Scan();
        try {
            Bindings.collect(scan, scanBudget);
        } catch (LinkageError | RuntimeException failure) {
            report(diagnostics, "RECIPE_SOURCE_UNAVAILABLE", "配方接口不可用，未发布索引 " + failure.getClass().getSimpleName());
            return Optional.empty();
        }
        if (scan.truncated) {
            report(diagnostics, "RECIPE_SCAN_LIMIT", "配方扫描达到预算，未发布不完整的索引");
            return Optional.empty();
        }
        if (scan.skipped > 0) report(diagnostics, "UNSUPPORTED_RECIPES", "已跳过不支持的配方 " + scan.skipped + " 条");
        return Optional.of(new CraftingPlanner(new ArrayList<>(scan.variants.values())));
    }

    private static void report(DiagnosticsReporter sink, String code, String message) {
        sink.record(DiagnosticsEvent.builder(code, "feature-crafting", DiagCategory.ACTION_TRACE, DiagSeverity.WARN)
            .reasonCode(code).message(message).build());
    }

    private static final class Scan {
        final Map<String, Recipe> variants = new LinkedHashMap<>();
        int skipped;
        boolean truncated;
    }

    // Isolate optional class linkage as well as reads. Based on GTNHRTS GtRecipeReader.index/isAvailable.
    private static final class Bindings {
        static void collect(Scan scan, int remaining) {
            for (RecipeMap<?> map : Arrays.asList(RecipeMaps.benderRecipes, RecipeMaps.compressorRecipes,
                RecipeMaps.wiremillRecipes, RecipeMaps.hammerRecipes)) {
                for (GTRecipe row : map.getAllRecipes()) {
                    if (remaining-- <= 0) {
                        scan.truncated = true;
                        return;
                    }
                    Recipe recipe = read(map.unlocalizedName, row);
                    if (recipe == null) scan.skipped++;
                    else scan.variants.putIfAbsent(recipe.id, recipe);
                }
            }
        }

        private static Recipe read(String type, GTRecipe row) {
            if (row == null || !row.mEnabled || row.mFakeRecipe || row.mHidden || row.mEUt < 0 || row.mDuration < 1
                || row.mSpecialItems != null || row.mSpecialValue != 0 || row.mNeedsEmptyOutput || row.isNBTSensitive
                || row.mInputs == null || row.mInputs.length == 0 || row.mOutputs == null || row.mOutputs.length != 1
                || (row.mFluidInputs != null && row.mFluidInputs.length > 0)
                || (row.mFluidOutputs != null && row.mFluidOutputs.length > 0)
                || row.getMetadataOrDefault(GTRecipeConstants.LOW_GRAVITY, false)) return null;

            ItemStack out = row.mOutputs[0];
            ItemKey output = key(out);
            if (output == null || out.stackSize <= 0) return null;
            boolean recovery = row.getMetadataOrDefault(GTRecipeConstants.RECYCLE, false);
            boolean cleanroom = row.getMetadataOrDefault(GTRecipeConstants.CLEANROOM, false);
            int heat = row.getMetadataOrDefault(GTRecipeConstants.COIL_HEAT, 0);
            int chance = row.getOutputChance(0);
            StringBuilder id = new StringBuilder(type).append('/').append(output).append('*').append(out.stackSize)
                .append('/').append(row.mEUt).append('/').append(row.mDuration).append('/').append(heat)
                .append('/').append(cleanroom).append('/').append(recovery).append('/').append(chance);
            List<Recipe.Input> inputs = new ArrayList<>();
            boolean consumes = false;
            for (int i = 0; i < row.mInputs.length; i++) {
                ItemStack stack = row.mInputs[i];
                ItemKey item = key(stack);
                if (item == null || stack.stackSize < 0 || row.getInputChance(i) != 10000) return null;
                id.append('/').append(item).append('*').append(stack.stackSize);
                if (stack.stackSize == 0) {
                    inputs.add(Recipe.Input.tool(item, 0));
                } else {
                    consumes = true;
                    inputs.add(Recipe.Input.consume(Material.item(item), stack.stackSize));
                }
            }
            if (!consumes) return null;
            return Recipe.machine(id.toString(), Material.item(output), out.stackSize, inputs,
                new Recipe.Requirement(type, row.mEUt, heat, cleanroom), row.mDuration, recovery, chance == 10000);
        }

        private static ItemKey key(ItemStack stack) {
            if (stack == null || stack.getItem() == null || stack.hasTagCompound()
                || stack.getItemDamage() < 0 || stack.getItemDamage() == OreDictionary.WILDCARD_VALUE) return null;
            String name = GameData.getItemRegistry().getNameForObject(stack.getItem());
            return name == null || name.trim().isEmpty() ? null : new ItemKey(name, stack.getItemDamage());
        }
    }
}
