package com.gtnhflow.feature.crafting.core.planner;

import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.ItemKey;

/** An exact key, in pieces or mB. Never use a display name or a digest hash alone as identity. */
public final class Material {

    private final ItemKey item;
    private final FluidKey fluid;

    public static Material item(ItemKey key) {
        return new Material(Objects.requireNonNull(key), null);
    }

    public static Material fluid(FluidKey key) {
        return new Material(null, Objects.requireNonNull(key));
    }

    private Material(ItemKey item, FluidKey fluid) {
        this.item = item;
        this.fluid = fluid;
    }

    public Optional<ItemKey> item() {
        return Optional.ofNullable(item);
    }

    public Optional<FluidKey> fluid() {
        return Optional.ofNullable(fluid);
    }

    public boolean isFluid() {
        return fluid != null;
    }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof Material)) return false;
        Material other = (Material) obj;
        return Objects.equals(item, other.item) && Objects.equals(fluid, other.fluid);
    }

    @Override
    public int hashCode() {
        return Objects.hash(item, fluid);
    }

    @Override
    public String toString() {
        return isFluid() ? fluid.toString() : item.toString();
    }
}
