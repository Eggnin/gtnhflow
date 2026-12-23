package com.gtnhflow.api.publicapi.model;

import java.util.Objects;
import java.util.Optional;

/**
 * Immutable snapshot of a single fluid tank/slot with millibucket volume and capacity bounds.
 */
public final class FluidSlotSnapshot {

    private final int tankIndex;
    private final SlotPresence presence;
    private final FluidKey fluidKey;
    private final long amountMb;
    private final long capacityMb;

    private FluidSlotSnapshot(int tankIndex, SlotPresence presence, FluidKey fluidKey, long amountMb, long capacityMb) {
        if (tankIndex < 0) {
            throw new IllegalArgumentException("tankIndex must be >= 0, got " + tankIndex);
        }
        if (amountMb < 0L) {
            throw new IllegalArgumentException("amountMb must be >= 0, got " + amountMb);
        }
        if (capacityMb < 0L) {
            throw new IllegalArgumentException("capacityMb must be >= 0, got " + capacityMb);
        }
        this.tankIndex = tankIndex;
        this.presence = Objects.requireNonNull(presence, "presence");
        this.fluidKey = fluidKey;
        this.amountMb = amountMb;
        this.capacityMb = capacityMb;
    }

    public static FluidSlotSnapshot unknown(int tankIndex) {
        return new FluidSlotSnapshot(tankIndex, SlotPresence.UNKNOWN, null, 0L, 0L);
    }

    public static FluidSlotSnapshot empty(int tankIndex, long capacityMb) {
        return new FluidSlotSnapshot(tankIndex, SlotPresence.EMPTY, null, 0L, capacityMb);
    }

    public static FluidSlotSnapshot occupied(int tankIndex, FluidKey fluidKey, long amountMb, long capacityMb) {
        Objects.requireNonNull(fluidKey, "fluidKey");
        if (amountMb <= 0L) {
            throw new IllegalArgumentException("Occupied fluid tank amountMb must be > 0, got " + amountMb);
        }
        return new FluidSlotSnapshot(tankIndex, SlotPresence.OCCUPIED, fluidKey, amountMb, capacityMb);
    }

    public int tankIndex() {
        return tankIndex;
    }

    public SlotPresence presence() {
        return presence;
    }

    public Optional<FluidKey> fluidKey() {
        return Optional.ofNullable(fluidKey);
    }

    public long amountMb() {
        return amountMb;
    }

    public long capacityMb() {
        return capacityMb;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof FluidSlotSnapshot)) {
            return false;
        }
        FluidSlotSnapshot other = (FluidSlotSnapshot) o;
        return tankIndex == other.tankIndex
            && amountMb == other.amountMb
            && capacityMb == other.capacityMb
            && presence == other.presence
            && Objects.equals(fluidKey, other.fluidKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tankIndex, presence, fluidKey, amountMb, capacityMb);
    }

    @Override
    public String toString() {
        return "FluidSlotSnapshot{tank=" + tankIndex
            + ", presence=" + presence
            + (fluidKey != null ? ", fluid=" + fluidKey : "")
            + ", amountMb=" + amountMb
            + "/" + capacityMb
            + "}";
    }
}
