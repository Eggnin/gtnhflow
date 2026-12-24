package com.gtnhflow.platform.perception;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.perception.ConservativeStockSummary;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;

/** Session-bound personal endpoint. The anchor records where it was selected, never a physical chest. */
final class HeldStorage {

    private TargetRef ref;
    private ContainerInventorySnapshot display;
    private long token;
    private long serial;

    void clear() {
        ref = null;
        display = null;
        token = 0;
    }

    Optional<TargetRef> resolve(WorldProbeAccess world, SessionId session, DimensionId dim) {
        long current = session == null ? 0L : world.heldTerminalToken();
        if (current != token || ref != null && (!ref.sessionId()
            .equals(session)
            || !ref.dimensionId()
                .equals(dim)))
            clear();
        if (current <= 0L) return Optional.empty();
        if (ref == null) {
            BlockPos3 position = world.playerPosition()
                .orElse(null);
            if (position == null) return Optional.empty();
            token = current;
            ref = new TargetRef(
                session,
                dim,
                position,
                "held",
                ++serial,
                new ResourceKey("storage.portable", dim, "selected-terminal"));
        }
        return Optional.of(ref);
    }

    static boolean isHeld(TargetRef target) {
        return "storage.portable".equals(
            target.resourceKey()
                .namespace())
            && target.endpointId()
                .filter("held"::equals)
                .isPresent();
    }

    Optional<ContainerInventorySnapshot> display() {
        return Optional.ofNullable(display);
    }

    Optional<ContainerInventorySnapshot> update(TargetRef target, SnapshotStamp stamp, List<SlotSnapshot> items,
        List<FluidSlotSnapshot> fluids) {
        if (!target.equals(ref)) return Optional.empty();
        if (display == null || !display.itemSlots()
            .equals(items)
            || !display.fluidSlots()
                .equals(fluids)) {
            display = new ContainerInventorySnapshot(target, stamp, false, items, fluids);
        }
        return display();
    }

    /** A held terminal may mirror any of the placed stores. Never sum these two views. */
    static ConservativeStockSummary include(ConservativeStockSummary base, ContainerInventorySnapshot held) {
        Map<ItemKey, Long> items = new LinkedHashMap<>(base.safeItemCounts());
        Map<FluidKey, Long> fluids = new LinkedHashMap<>(base.safeFluidAmountsMb());
        Set<ItemKey> duplicateItems = new LinkedHashSet<>(base.unprovenOverlapItems());
        Set<FluidKey> duplicateFluids = new LinkedHashSet<>(base.unprovenOverlapFluids());
        Set<ResourceKey> resources = new LinkedHashSet<>(base.countedResources());
        resources.add(
            held.targetRef()
                .resourceKey());
        for (SlotSnapshot row : held.itemSlots()) {
            if (row.count() > 0) row.itemKey()
                .ifPresent(key -> {
                    if (items.containsKey(key)) duplicateItems.add(key);
                    items.merge(key, row.count(), Math::max);
                });
        }
        for (FluidSlotSnapshot row : held.fluidSlots()) {
            if (row.amountMb() > 0) row.fluidKey()
                .ifPresent(key -> {
                    if (fluids.containsKey(key)) duplicateFluids.add(key);
                    fluids.merge(key, row.amountMb(), Math::max);
                });
        }
        return new ConservativeStockSummary(
            items,
            fluids,
            duplicateItems,
            duplicateFluids,
            resources,
            base.deduplicatedEntryCount());
    }
}
