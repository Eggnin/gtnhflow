package com.gtnhflow.feature.crafting.core.planner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.feature.crafting.core.fluid.FluidCarrier;

/** Immutable, exact recipe variant. The adapter resolves alternatives before publishing a variant. */
public final class Recipe {

    public final String id;
    public final Material output;
    public final long yield;
    public final List<Input> inputs;
    public final Requirement requirement;
    public final long ticks;
    public final boolean recovery;
    public final boolean guaranteed;
    public final boolean needsMachineBinding;

    public Recipe(String id, Material output, long yield, List<Input> inputs, Requirement requirement,
        long ticks, boolean recovery, boolean guaranteed) {
        this(id, output, yield, inputs, requirement, ticks, recovery, guaranteed, false);
    }

    public static Recipe machine(String id, Material output, long outputCount, List<Input> inputs,
        Requirement requirement, long ticks, boolean recovery, boolean guaranteed) {
        return new Recipe(id, output, outputCount, inputs, requirement, ticks, recovery, guaranteed, true);
    }

    private Recipe(String id, Material output, long yield, List<Input> inputs, Requirement requirement,
        long ticks, boolean recovery, boolean guaranteed, boolean needsMachineBinding) {
        this.id = nonBlank(id);
        this.output = Objects.requireNonNull(output);
        if (yield < 1 || ticks < 0 || inputs.isEmpty()) throw new IllegalArgumentException("配方数量或耗时无效");
        this.yield = yield;
        List<Input> copy = new ArrayList<>(inputs);
        copy.forEach(Objects::requireNonNull);
        this.inputs = Collections.unmodifiableList(copy);
        this.requirement = Objects.requireNonNull(requirement);
        this.ticks = ticks;
        this.recovery = recovery;
        this.guaranteed = guaranteed;
        this.needsMachineBinding = needsMachineBinding;
    }

    private static String nonBlank(String value) {
        if (value.trim().isEmpty()) throw new IllegalArgumentException("配方或设备标识为空");
        return value.trim();
    }

    public static final class Requirement {
        public final String type;
        public final long voltage;
        public final int heat;
        public final boolean cleanroom;

        public Requirement(String type, long voltage, int heat, boolean cleanroom) {
            this.type = nonBlank(type);
            if (voltage < 0 || heat < 0) throw new IllegalArgumentException("电压和炉温不能为负");
            this.voltage = voltage;
            this.heat = heat;
            this.cleanroom = cleanroom;
        }

        public boolean meets(Requirement required) {
            return type.equals(required.type) && voltage >= required.voltage && heat >= required.heat
                && (!required.cleanroom || cleanroom);
        }
    }

    public static final class Input {
        public final Material material;
        public final long quantity;
        public final boolean tool;
        public final long wearPerBatch;
        public final Optional<FluidCarrier> carrier;

        private Input(Material material, long quantity, boolean tool, long wearPerBatch, FluidCarrier carrier) {
            this.material = Objects.requireNonNull(material);
            if (quantity < 1 || wearPerBatch < 0) throw new IllegalArgumentException("用量或磨损无效");
            this.quantity = quantity;
            this.tool = tool;
            this.wearPerBatch = wearPerBatch;
            this.carrier = Optional.ofNullable(carrier);
        }

        public static Input consume(Material material, long quantity) {
            return new Input(material, quantity, false, 0, null);
        }

        public static Input carry(FluidKey fluid, long amountMb, FluidCarrier carrier) {
            return new Input(Material.fluid(fluid), amountMb, false, 0, Objects.requireNonNull(carrier));
        }

        /** One tool position. Multiple positions in the same stage require distinct tools. */
        public static Input tool(ItemKey key, long wearPerBatch) {
            return new Input(Material.item(key), 1, true, wearPerBatch, null);
        }
    }
}
