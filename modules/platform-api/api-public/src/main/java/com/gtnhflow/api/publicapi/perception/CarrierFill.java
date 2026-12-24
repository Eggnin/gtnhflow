package com.gtnhflow.api.publicapi.perception;

import java.util.Objects;

import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.ItemKey;

/** Verified conversion of one empty container in the selected hotbar slot. */
public final class CarrierFill {

    private final int index;
    private final ItemKey empty;
    private final ItemKey filled;
    private final FluidKey fluid;
    private final int count;
    private final int amount;

    public CarrierFill(int index, ItemKey empty, ItemKey filled, FluidKey fluid, int count, int amountMb) {
        this.empty = Objects.requireNonNull(empty);
        this.filled = Objects.requireNonNull(filled);
        this.fluid = Objects.requireNonNull(fluid);
        if (index < 0 || index >= 9 || count <= 0 || count > 64 || amountMb <= 0 || empty.equals(filled)) {
            throw new IllegalArgumentException("无效的手持容器");
        }
        this.index = index;
        this.count = count;
        this.amount = amountMb;
    }

    public int slot() {
        return index;
    }

    public ItemKey empty() {
        return empty;
    }

    public ItemKey filled() {
        return filled;
    }

    public FluidKey fluid() {
        return fluid;
    }

    public int count() {
        return count;
    }

    public int amountMb() {
        return amount;
    }
}
