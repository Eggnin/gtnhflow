package com.gtnhflow.feature.crafting.adapter;

import java.util.Optional;

import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Role;
import com.gtnhflow.feature.crafting.core.multiblock.MachineCatalog;
import com.gtnhflow.feature.crafting.core.planner.Recipe;
import com.gtnhflow.feature.crafting.core.singleblock.SolidSlots;

import gregtech.api.GregTechAPI;
import gregtech.api.enums.GTValues;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachineWithRecipe;
import gregtech.api.metatileentity.implementations.MTEHatchInput;
import gregtech.api.metatileentity.implementations.MTEHatchInputBus;
import gregtech.api.metatileentity.implementations.MTEHatchOutput;
import gregtech.api.metatileentity.implementations.MTEHatchOutputBus;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.recipe.RecipeMap;
import gregtech.common.tileentities.machines.multi.MTEIndustrialForgeHammer;
import gregtech.common.tileentities.machines.multi.MTEIndustrialWireMill;
import gregtech.common.tileentities.machines.multi.compressor.MTEIndustrialCompressor;

/** Static model lookup only. No world scan, controller port list or guessed input voltage. */
public final class GtMachineCatalog implements MachineCatalog {

    private final Thread clientThread = Thread.currentThread();

    @Override
    public Optional<Model> identify(int id, TargetTelemetrySnapshot sample) {
        if (Thread.currentThread() != clientThread) throw new IllegalStateException("请在客户端主线程核对设备");
        EvidenceValue<String> tile = sample.attributes().get("tileTypeId");
        if (tile == null || !tile.isKnown() || !"BaseMetaTileEntity".equals(tile.value().get())) return Optional.empty();
        try {
            Model model = Types.lookup(id, sample);
            if (model == null) return Optional.empty();
            String expected = model.role.port() ? "container" : "machine";
            return expected.equals(sample.targetRef().resourceKey().namespace()) ? Optional.of(model) : Optional.empty();
        } catch (LinkageError | RuntimeException failure) {
            throw new IllegalStateException("设备型号接口不可用 " + sample.targetRef().position(), failure);
        }
    }

    private static final class Types {
        static Model lookup(int id, TargetTelemetrySnapshot sample) {
            if (id <= 0 || id >= GregTechAPI.METATILEENTITIES.length) return null;
            IMetaTileEntity part = GregTechAPI.METATILEENTITIES[id];
            if (part == null) return null;
            // Exact ordinary port families only. Network proxies and specialized subclasses stay unavailable.
            Class<?> type = part.getClass();
            if (type == MTEHatchInputBus.class) return new Model(Role.ITEM_IN, null, 0, 0);
            if (type == MTEHatchOutputBus.class) return new Model(Role.ITEM_OUT, null, 0, 0);
            if (type == MTEHatchInput.class) return new Model(Role.FLUID_IN, null, 0, 0);
            if (type == MTEHatchOutput.class) return new Model(Role.FLUID_OUT, null, 0, 0);
            if (type == MTEBasicMachineWithRecipe.class) {
                MTEBasicMachineWithRecipe machine = (MTEBasicMachineWithRecipe) part;
                SolidSlots slots = machine.mInputSlotCount > 0 && machine.mOutputItems != null && machine.mOutputItems.length == 1
                    ? new SolidSlots(machine.getInputSlot(), machine.mInputSlotCount, machine.getOutputSlot(),
                        machine.getCircuitSlot(), machine.getSpecialSlotIndex()) : null;
                return new Model(Role.SINGLE, capability(machine.getRecipeMap(), machine.mTier), 0, 0, slots);
            }
            if (type != MTEIndustrialWireMill.class && type != MTEIndustrialCompressor.class
                && type != MTEIndustrialForgeHammer.class) return null;
            RecipeMap<?> map = ((MTEMultiBlockBase) part).getRecipeMap();
            EvidenceValue<String> tier = sample.attributes().get("energyTier");
            Recipe.Requirement capacity = tier != null && tier.isKnown()
                ? capability(map, Integer.parseInt(tier.value().get())) : null;
            // Orientation-independent outer bounds only reject impossible positions. They never establish ownership.
            if (type == MTEIndustrialWireMill.class) return new Model(Role.CONTROLLER, capacity, 3, 2);
            if (type == MTEIndustrialCompressor.class) return new Model(Role.CONTROLLER, capacity, 6, 6);
            return new Model(Role.CONTROLLER, capacity, 4, 6);
        }

        private static Recipe.Requirement capability(RecipeMap<?> map, int tier) {
            if (map == null || tier < 0 || tier >= GTValues.V.length) return null;
            return new Recipe.Requirement(map.unlocalizedName, GTValues.V[tier], 0, false);
        }
    }
}
