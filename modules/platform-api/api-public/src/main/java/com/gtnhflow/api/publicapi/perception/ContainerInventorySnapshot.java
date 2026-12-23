package com.gtnhflow.api.publicapi.perception;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;

/**
 * Deeply immutable snapshot of a container's item and fluid contents.
 *
 * <p>{@link #slotOrderTrusted()} distinguishes display-only merged caches (e.g. HoloInventory)
 * from authoritative open-window container syncs so display indices are never used for clicking
 * (specs/platform-perception.md §1).
 */
public final class ContainerInventorySnapshot {

    private final TargetRef targetRef;
    private final SnapshotStamp stamp;
    private final boolean slotOrderTrusted;
    private final List<SlotSnapshot> itemSlots;
    private final List<FluidSlotSnapshot> fluidSlots;

    public ContainerInventorySnapshot(
        TargetRef targetRef,
        SnapshotStamp stamp,
        boolean slotOrderTrusted,
        List<SlotSnapshot> itemSlots,
        List<FluidSlotSnapshot> fluidSlots) {
        this.targetRef = Objects.requireNonNull(targetRef, "targetRef");
        this.stamp = Objects.requireNonNull(stamp, "stamp");
        this.slotOrderTrusted = slotOrderTrusted;
        this.itemSlots = copyList(itemSlots, "itemSlots element");
        this.fluidSlots = copyList(fluidSlots, "fluidSlots element");
    }

    public TargetRef targetRef() {
        return targetRef;
    }

    public SnapshotStamp stamp() {
        return stamp;
    }

    public boolean slotOrderTrusted() {
        return slotOrderTrusted;
    }

    public List<SlotSnapshot> itemSlots() {
        return itemSlots;
    }

    public List<FluidSlotSnapshot> fluidSlots() {
        return fluidSlots;
    }

    private static <T> List<T> copyList(List<T> input, String elementName) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyList();
        }
        List<T> copy = new ArrayList<T>(input.size());
        for (T element : input) {
            copy.add(Objects.requireNonNull(element, elementName));
        }
        return Collections.unmodifiableList(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ContainerInventorySnapshot)) {
            return false;
        }
        ContainerInventorySnapshot other = (ContainerInventorySnapshot) o;
        return slotOrderTrusted == other.slotOrderTrusted
            && targetRef.equals(other.targetRef)
            && stamp.equals(other.stamp)
            && itemSlots.equals(other.itemSlots)
            && fluidSlots.equals(other.fluidSlots);
    }

    @Override
    public int hashCode() {
        return Objects.hash(targetRef, stamp, slotOrderTrusted, itemSlots, fluidSlots);
    }

    @Override
    public String toString() {
        return "ContainerInventorySnapshot{target=" + targetRef.position()
            + ", source=" + stamp.telemetrySource()
            + ", trustedOrder=" + slotOrderTrusted
            + ", items=" + itemSlots.size()
            + ", fluids=" + fluidSlots.size()
            + "}";
    }
}
