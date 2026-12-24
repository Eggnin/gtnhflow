package com.gtnhflow.api.publicapi.perception;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.ItemKey;

/**
 * Conservative inventory aggregation across known containers that strictly prevents double-counting
 * shared physical resources and refuses to blindly sum sources whose independence cannot be proven
 * (specs/platform-perception.md §1 & §3.1, P01).
 */
public final class ConservativeStockSummary {

    private final Map<ItemKey, Long> safeItemCounts;
    private final Map<FluidKey, Long> safeFluidAmountsMb;
    private final Set<ItemKey> unprovenOverlapItems;
    private final Set<FluidKey> unprovenOverlapFluids;
    private final Set<ResourceKey> countedResources;
    private final int deduplicatedEntryCount;

    public ConservativeStockSummary(
        Map<ItemKey, Long> safeItemCounts,
        Map<FluidKey, Long> safeFluidAmountsMb,
        Set<ItemKey> unprovenOverlapItems,
        Set<FluidKey> unprovenOverlapFluids,
        Set<ResourceKey> countedResources,
        int deduplicatedEntryCount) {
        this.safeItemCounts = copyLongMap(safeItemCounts);
        this.safeFluidAmountsMb = copyLongMap(safeFluidAmountsMb);
        this.unprovenOverlapItems = copySet(unprovenOverlapItems);
        this.unprovenOverlapFluids = copySet(unprovenOverlapFluids);
        this.countedResources = copySet(countedResources);
        this.deduplicatedEntryCount = Math.max(0, deduplicatedEntryCount);
    }

    public Map<ItemKey, Long> safeItemCounts() {
        return safeItemCounts;
    }

    public long safeItemCount(ItemKey itemKey) {
        Long value = safeItemCounts.get(Objects.requireNonNull(itemKey, "itemKey"));
        return value == null ? 0L : value.longValue();
    }

    public Map<FluidKey, Long> safeFluidAmountsMb() {
        return safeFluidAmountsMb;
    }

    public long safeFluidAmountMb(FluidKey fluidKey) {
        Long value = safeFluidAmountsMb.get(Objects.requireNonNull(fluidKey, "fluidKey"));
        return value == null ? 0L : value.longValue();
    }

    public Set<ItemKey> unprovenOverlapItems() {
        return unprovenOverlapItems;
    }

    public Set<FluidKey> unprovenOverlapFluids() {
        return unprovenOverlapFluids;
    }

    public Set<ResourceKey> countedResources() {
        return countedResources;
    }

    public int deduplicatedEntryCount() {
        return deduplicatedEntryCount;
    }

    private static <K> Map<K, Long> copyLongMap(Map<K, Long> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<K, Long>(input));
    }

    private static <T> Set<T> copySet(Set<T> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptySet();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<T>(input));
    }
}
