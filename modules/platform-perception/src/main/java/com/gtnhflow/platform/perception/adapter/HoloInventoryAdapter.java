package com.gtnhflow.platform.perception.adapter;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidTankInfo;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

import net.dries007.holoInventory.client.Renderer;
import net.dries007.holoInventory.util.Coord;
import net.dries007.holoInventory.util.NamedData;

/**
 * Isolated HoloInventory client display-cache reader (GTNH 2.9.2 HoloInventory 2.5.18-GTNH).
 *
 * <p>All snapshots extracted here are display-only estimates ({@code TelemetrySource.HOLO_CACHE})
 * and MUST NEVER be treated as trusted slot layouts for clicking (specs/platform-perception.md §1).
 */
public final class HoloInventoryAdapter {

    public static final String ADAPTER_ID = "holo_inventory";

    private final Mc1710ItemKeyAdapter keyAdapter;
    private final OptionalBridge<LiveHoloBridge> bridge;

    public HoloInventoryAdapter(Mc1710ItemKeyAdapter keyAdapter) {
        this.keyAdapter = Objects.requireNonNull(keyAdapter, "keyAdapter");
        bridge = new OptionalBridge<>(ADAPTER_ID, "holoinventory", LiveHoloBridge::new);
    }

    public PerceptionAdapterStatus status() {
        return bridge.status();
    }

    public boolean isAvailable() {
        return status().available();
    }

    /**
     * Reads all cached display entries currently held by HoloInventory for {@code dimensionId} on
     * the client main thread.
     */
    public List<HoloEntry> readDimensionDisplayCache(
        DimensionId dimensionId, java.util.function.Predicate<BlockPos3> visible) {
        if (!isAvailable() || dimensionId == null) {
            return Collections.emptyList();
        }
        return bridge.read(live -> live.readForDimension(dimensionId.value(), keyAdapter, visible), Collections.emptyList());
    }

    public static final class HoloEntry {

        private final BlockPos3 position;
        private final List<SlotSnapshot> itemSlots;
        private final List<FluidSlotSnapshot> fluidSlots;

        public HoloEntry(BlockPos3 position, List<SlotSnapshot> itemSlots, List<FluidSlotSnapshot> fluidSlots) {
            this.position = Objects.requireNonNull(position, "position");
            this.itemSlots = Collections.unmodifiableList(new ArrayList<SlotSnapshot>(itemSlots));
            this.fluidSlots = Collections.unmodifiableList(new ArrayList<FluidSlotSnapshot>(fluidSlots));
        }

        public BlockPos3 position() {
            return position;
        }

        public List<SlotSnapshot> itemSlots() {
            return itemSlots;
        }

        public List<FluidSlotSnapshot> fluidSlots() {
            return fluidSlots;
        }
    }

    private static final class LiveHoloBridge {

        // Renderer replaces cache values on a new sync. Polling an unchanged entry must not
        // refresh its stamp, including after a world switch or a block replacement.
        private final Map<Coord, Object> lastItems = new java.util.HashMap<>();
        private final Map<Coord, Object> lastFluids = new java.util.HashMap<>();
        private final Field fTileInventoryMap;
        private final Field fTileFluidHandlerMap;

        private LiveHoloBridge() {
            try {
                this.fTileInventoryMap = Renderer.class.getField("tileInventoryMap");
                this.fTileFluidHandlerMap = Renderer.class.getField("tileFluidHandlerMap");
                Object inv = fTileInventoryMap.get(null);
                Object fl = fTileFluidHandlerMap.get(null);
                if (!(inv instanceof Map) || !(fl instanceof Map)) {
                    throw new IllegalStateException("HoloInventory Renderer maps are unavailable");
                }
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("HoloInventory Renderer fields changed: " + ex.getMessage(), ex);
            }
        }

        @SuppressWarnings("unchecked")
        private List<HoloEntry> readForDimension(
            int dimId, Mc1710ItemKeyAdapter keyAdapter, java.util.function.Predicate<BlockPos3> visible) {
            List<HoloEntry> out = new ArrayList<HoloEntry>();
            Map<Coord, NamedData<ItemStack[]>> invMap;
            Map<Coord, List<FluidTankInfo>> fluidMap;
            try {
                invMap = (Map<Coord, NamedData<ItemStack[]>>) fTileInventoryMap.get(null);
                fluidMap = (Map<Coord, List<FluidTankInfo>>) fTileFluidHandlerMap.get(null);
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException("HoloInventory cache unavailable", ex);
            }
            lastItems.keySet().retainAll(invMap.keySet());
            lastFluids.keySet().retainAll(fluidMap.keySet());
            java.util.Set<Coord> coordinates = new java.util.LinkedHashSet<>(invMap.keySet());
            coordinates.addAll(fluidMap.keySet());
            for (Coord coord : coordinates) {
                if (coord == null || coord.dim != dimId) {
                    continue;
                }
                NamedData<ItemStack[]> named = invMap.get(coord);
                List<FluidTankInfo> tanks = fluidMap.get(coord);
                boolean newItems = named != null && lastItems.put(coord, named) != named;
                boolean newFluids = tanks != null && lastFluids.put(coord, tanks) != tanks;
                if (!newItems && !newFluids) {
                    continue;
                }
                BlockPos3 pos = new BlockPos3(
                    (int) Math.floor(coord.x),
                    (int) Math.floor(coord.y),
                    (int) Math.floor(coord.z));
                // Remember denied values by identity only. A grant must not revive an old cache entry.
                if (!visible.test(pos)) {
                    continue;
                }
                List<SlotSnapshot> items = newItems && named.data != null ? convertStacks(named.data, keyAdapter) : Collections.emptyList();
                List<FluidSlotSnapshot> fluids = newFluids ? convertFluids(tanks, keyAdapter) : Collections.emptyList();
                out.add(new HoloEntry(pos, items, fluids));
            }
            return out;
        }

        private static List<SlotSnapshot> convertStacks(ItemStack[] stacks, Mc1710ItemKeyAdapter keyAdapter) {
            List<SlotSnapshot> slots = new ArrayList<SlotSnapshot>(stacks.length);
            for (int i = 0; i < stacks.length; i++) {
                ItemStack stack = stacks[i];
                if (stack == null || stack.getItem() == null) {
                    slots.add(SlotSnapshot.empty(i));
                    continue;
                }
                ItemKey key = keyAdapter.fromItemStack(stack).orElse(null);
                if (key == null) {
                    slots.add(SlotSnapshot.unknown(i));
                } else if (stack.stackSize <= 0) {
                    slots.add(SlotSnapshot.zeroQuantity(i, key));
                } else {
                    slots.add(SlotSnapshot.occupied(i, key, stack.stackSize));
                }
            }
            return slots;
        }

        private static List<FluidSlotSnapshot> convertFluids(
            List<FluidTankInfo> tanks,
            Mc1710ItemKeyAdapter keyAdapter) {
            if (tanks == null || tanks.isEmpty()) {
                return Collections.emptyList();
            }
            List<FluidSlotSnapshot> out = new ArrayList<FluidSlotSnapshot>(tanks.size());
            for (int i = 0; i < tanks.size(); i++) {
                FluidTankInfo info = tanks.get(i);
                if (info == null || info.capacity < 0 || (info.fluid != null
                    && (info.fluid.getFluid() == null || info.fluid.amount < 0))) {
                    out.add(FluidSlotSnapshot.unknown(i));
                    continue;
                }
                long cap = Math.max(0L, info.capacity);
                if (info.fluid == null || info.fluid.getFluid() == null || info.fluid.amount <= 0) {
                    out.add(FluidSlotSnapshot.empty(i, cap));
                } else {
                    FluidKey fk = keyAdapter.fromFluidStack(info.fluid).orElse(null);
                    if (fk == null) {
                        out.add(FluidSlotSnapshot.unknown(i));
                    } else {
                        out.add(FluidSlotSnapshot.occupied(i, fk, info.fluid.amount, cap));
                    }
                }
            }
            return out;
        }
    }
}
