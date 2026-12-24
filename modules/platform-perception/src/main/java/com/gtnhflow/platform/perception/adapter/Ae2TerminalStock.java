package com.gtnhflow.platform.perception.adapter;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;

import com.google.common.collect.MapMaker;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;

/** Client thread only. A terminal may be mid-sync even when every currently known row was read. */
final class Ae2TerminalStock {

    private static final int POLL_TICKS = 10;
    static final int KEYS_PER_TICK = 256;

    // ItemRepo.postUpdate resets the counts on an existing precise key. Only cache the identity
    // conversion, never its mutable quantity. Weak identity keys cannot retain removed stacks.
    private final Map<IAEItemStack, Optional<ItemKey>> items = new MapMaker().weakKeys().makeMap();
    private final Map<IAEFluidStack, Optional<FluidKey>> fluids = new MapMaker().weakKeys().makeMap();
    private WeakReference<Object> window;
    private int delay;
    private int remaining;
    private Map<ItemKey, Long> lastItems;
    private Map<FluidKey, Long> lastFluids;

    void reset() {
        if (window == null) return;
        window = null;
        items.clear();
        fluids.clear();
        lastItems = null;
        lastFluids = null;
        delay = 0;
    }

    boolean due(Object current) {
        if (window == null || window.get() != current) {
            reset();
            window = new WeakReference<>(current);
        }
        return delay-- <= 0;
    }

    void unavailable(BiConsumer<List<SlotSnapshot>, List<FluidSlotSnapshot>> publish) {
        update(Collections.emptyMap(), Collections.emptyMap(), publish);
    }

    void sample(Iterable<IAEItemStack> itemRows, Iterable<IAEFluidStack> fluidRows,
        Function<IAEItemStack, Optional<ItemKey>> itemKey, Function<IAEFluidStack, Optional<FluidKey>> fluidKey,
        BiConsumer<List<SlotSnapshot>, List<FluidSlotSnapshot>> publish) {
        remaining = KEYS_PER_TICK;
        if (!prepare(itemRows, items, itemKey) || !prepare(fluidRows, fluids, fluidKey)) {
            // Continue decoding on the next tick. Never stitch quantities from different ticks.
            delay = 0;
            return;
        }
        update(counts(itemRows, items), counts(fluidRows, fluids), publish);
    }

    private <S extends IAEStack<?>, K> boolean prepare(Iterable<S> rows, Map<S, Optional<K>> keys,
        Function<S, Optional<K>> decode) {
        for (S row : rows) {
            if (row.getStackSize() <= 0 || keys.containsKey(row)) continue;
            if (remaining == 0) return false;
            remaining--;
            keys.put(row, decode.apply(row));
        }
        return true;
    }

    private static <S extends IAEStack<?>, K> Map<K, Long> counts(Iterable<S> rows, Map<S, Optional<K>> keys) {
        Map<K, Long> result = new LinkedHashMap<>();
        for (S row : rows) {
            long count = row.getStackSize();
            if (count <= 0) continue;
            // Ignore zero-stock entries and never count the same precise key twice.
            keys.get(row).ifPresent(key -> result.merge(key, count, Math::max));
        }
        return result;
    }

    private void update(Map<ItemKey, Long> itemCounts, Map<FluidKey, Long> fluidCounts,
        BiConsumer<List<SlotSnapshot>, List<FluidSlotSnapshot>> publish) {
        delay = POLL_TICKS - 1;
        if (itemCounts.equals(lastItems) && fluidCounts.equals(lastFluids)) return;
        List<SlotSnapshot> itemRows = new ArrayList<>(itemCounts.size() + 1);
        itemCounts.forEach((key, count) -> itemRows.add(SlotSnapshot.occupied(itemRows.size(), key, count)));
        List<FluidSlotSnapshot> fluidRows = new ArrayList<>(fluidCounts.size() + 1);
        fluidCounts.forEach((key, amount) ->
            fluidRows.add(FluidSlotSnapshot.occupied(fluidRows.size(), key, amount, 0L)));
        // There is no last-packet flag. Absence, even with an empty list, never proves zero stock.
        itemRows.add(SlotSnapshot.unknown(itemRows.size()));
        fluidRows.add(FluidSlotSnapshot.unknown(fluidRows.size()));
        lastItems = itemCounts;
        lastFluids = fluidCounts;
        publish.accept(Collections.unmodifiableList(itemRows), Collections.unmodifiableList(fluidRows));
    }
}
