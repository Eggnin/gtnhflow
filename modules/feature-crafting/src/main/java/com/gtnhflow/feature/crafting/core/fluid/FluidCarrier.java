package com.gtnhflow.feature.crafting.core.fluid;

import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.ItemKey;

/** Planning facts only. A whole unit is never evidence of a verified machine fill path. */
public final class FluidCarrier {

    public static final int UNIT_MB = 1000;
    private static final ItemKey CELL = new ItemKey("IC2:itemFluidCell", 0);
    private static final ItemKey BUCKET = new ItemKey("minecraft:bucket", 0);
    private static final FluidKey WATER = new FluidKey("water");

    public final ItemKey empty;
    private final int capacityMb;
    private final boolean basicWaterUse;

    public FluidCarrier(ItemKey empty, int capacityMb, boolean basicWaterUse) {
        this.empty = Objects.requireNonNull(empty);
        this.capacityMb = capacityMb;
        this.basicWaterUse = basicWaterUse;
    }

    public static boolean isEmptyCell(ItemKey key) {
        return CELL.equals(key);
    }

    public Optional<String> rejection(FluidKey fluid, long amountMb) {
        boolean waterBucket = basicWaterUse && WATER.equals(fluid) && BUCKET.equals(empty);
        if (capacityMb != UNIT_MB || (!isEmptyCell(empty) && !waterBucket)) {
            return Optional.of("UNSUPPORTED_FLUID_CARRIER：仅支持通用流体单元或基础用水的原版水桶");
        }
        // GTNHRTS FluidContainers.isStageOutputFluidThousandMultiple, with no bootstrap or rounding.
        if (amountMb <= 0 || amountMb % UNIT_MB != 0) {
            return Optional.of("FLUID_REMAINDER：未验证余量去向，无法整单元搬运 " + amountMb + " mB");
        }
        return Optional.empty();
    }
}
