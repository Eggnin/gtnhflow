package com.gtnhflow.platform.perception.adapter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidStack;

import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.perception.PhysicalBlockInfo;

import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.ICoverable;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import com.cleanroommc.modularui.utils.item.IItemHandler;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEBasicTank;
import gregtech.common.tileentities.storage.MTEDigitalChestBase;
import gregtech.common.tileentities.storage.MTEDigitalTankBase;
import gtPlusPlus.xmod.gregtech.common.tileentities.storage.MTETieredTank;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.common.covers.Cover;
import gregtech.common.covers.CoverChest;

/**
 * Isolated instance-scoped GT5U perception adapter (GTNH 2.9.2 GT5-Unofficial 5.09.54.x), adapted
 * from proven GTNHRTS {@code GtMachineInspector}, {@code GtItemHolder}, {@code GtStorageTank}, and
 * {@code UnifiedStorageBridge} logic without mutable static state or business vocabulary.
 *
 * <p>Client-side controller fields are NEVER treated as proof of formed structure or zero
 * maintenance problems (matching GTNHRTS {@code ControllerStatus} discipline); authoritative machine
 * telemetry comes from verified {@code WAILA_TELEMETRY}.
 */
public final class Gt5uPerceptionAdapter {

    public static final String ADAPTER_ID = "gt5u";

    private final Mc1710ItemKeyAdapter keyAdapter;
    private final OptionalBridge<LiveGt5uBridge> bridge;

    public Gt5uPerceptionAdapter(Mc1710ItemKeyAdapter keyAdapter) {
        this.keyAdapter = Objects.requireNonNull(keyAdapter, "keyAdapter");
        bridge = new OptionalBridge<>(ADAPTER_ID, "gregtech", LiveGt5uBridge::new);
    }

    public PerceptionAdapterStatus status() {
        return bridge.status();
    }

    public boolean isAvailable() {
        return status().available();
    }

    Optional<StoragePort> storagePort(TileEntity tile) {
        return bridge.read(live -> Optional.ofNullable(live.storagePort(tile)), Optional.empty());
    }

    long machineToken(TileEntity te) {
        return bridge.read(live -> live.machineToken(te), 0L);
    }

    int componentId(TileEntity te) {
        return bridge.read(live -> live.componentId(te), 0);
    }

    static String coverEndpoint(int side) {
        return "gt_cover_side_" + side;
    }

    Map<String, Long> coverIdentities(TileEntity tile) {
        return bridge.read(live -> live.coverIdentities(tile), Collections.emptyMap());
    }

    public Optional<PhysicalBlockInfo.ContainerCategory> classifyTileEntity(TileEntity te) {
        if (!isAvailable() || te == null) {
            return Optional.empty();
        }
        return bridge.read(live -> live.classify(te), Optional.empty());
    }

    /**
     * Reads client-synced direct storage contents from GT digital chests (excluding virtual display
     * slot {@code mInventory[2]}!) and GT digital/tiered fluid tanks.
     */
    public Optional<DirectStorageRead> readDirectStorage(TileEntity te) {
        if (!isAvailable() || te == null) {
            return Optional.empty();
        }
        return bridge.read(live -> live.readDirectStorage(te, keyAdapter), Optional.empty());
    }

    /**
     * Reads client-synced {@code CoverChest} item holders mounted on the faces of a GT tile entity.
     */
    public Map<Integer, List<SlotSnapshot>> readItemHolderCovers(
        TileEntity te, java.util.function.IntPredicate visible) {
        if (!isAvailable() || te == null) {
            return Collections.emptyMap();
        }
        return bridge.read(live -> live.readCoverChests(te, keyAdapter, visible), Collections.emptyMap());
    }

    public static final class DirectStorageRead {

        private final List<SlotSnapshot> itemSlots;
        private final List<FluidSlotSnapshot> fluidSlots;

        public DirectStorageRead(List<SlotSnapshot> itemSlots, List<FluidSlotSnapshot> fluidSlots) {
            this.itemSlots = Collections.unmodifiableList(new ArrayList<SlotSnapshot>(itemSlots));
            this.fluidSlots = Collections.unmodifiableList(new ArrayList<FluidSlotSnapshot>(fluidSlots));
        }

        public List<SlotSnapshot> itemSlots() {
            return itemSlots;
        }

        public List<FluidSlotSnapshot> fluidSlots() {
            return fluidSlots;
        }
    }

    private static final class LiveGt5uBridge {

        StoragePort storagePort(TileEntity tile) {
            if (!(tile instanceof IGregTechTileEntity)) return null;
            IMetaTileEntity machine = ((IGregTechTileEntity) tile).getMetaTileEntity();
            if (machine instanceof MTEDigitalChestBase) return new StoragePort(StoragePort.Kind.OUTPUT, null);
            if (machine instanceof MTEDigitalTankBase || machine instanceof MTETieredTank) {
                return new StoragePort(StoragePort.Kind.TANK_WINDOW, null);
            }
            return null;
        }

        private final ComponentIdentities identities = new ComponentIdentities();

        // GTNHRTS ItemHolderStock keeps independent inventories on the six faces of a host.
        // Inspect only part identity here. The contents require their own endpoint's VIEW grant.
        private Map<String, Long> coverIdentities(TileEntity tile) {
            if (!(tile instanceof ICoverable) || tile.isInvalid()) return Collections.emptyMap();
            Map<String, Long> result = null;
            for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
                Cover cover = ((ICoverable) tile).getCoverAtSide(side);
                if (cover instanceof CoverChest) {
                    if (result == null) result = new LinkedHashMap<>();
                    result.put(coverEndpoint(side.ordinal()), identities.token(side.ordinal(), cover));
                }
            }
            return result == null ? Collections.emptyMap() : result;
        }

        private int componentId(TileEntity te) {
            if (!(te instanceof IGregTechTileEntity) || te.isInvalid()) return 0;
            IGregTechTileEntity tile = (IGregTechTileEntity) te;
            return tile.getMetaTileEntity() == null ? 0 : tile.getMetaTileID();
        }

        private long machineToken(TileEntity te) {
            if (!(te instanceof IGregTechTileEntity)) {
                return 0L;
            }
            IGregTechTileEntity gt = (IGregTechTileEntity) te;
            return identities.token(gt.getMetaTileID(), gt.getMetaTileEntity());
        }

        private LiveGt5uBridge() {
            // Verify key GT5U interfaces are resolvable at initialization time.
            IGregTechTileEntity.class.getName();
            IMetaTileEntity.class.getName();
        }

        private Optional<PhysicalBlockInfo.ContainerCategory> classify(TileEntity te) {
            if (!(te instanceof IGregTechTileEntity)) {
                return Optional.empty();
            }
            IGregTechTileEntity gt = (IGregTechTileEntity) te;
            IMetaTileEntity mte = gt.getMetaTileEntity();
            if (mte == null) {
                return Optional.of(PhysicalBlockInfo.ContainerCategory.NONE);
            }
            if (mte instanceof MTEDigitalChestBase || mte instanceof MTEDigitalTankBase || mte instanceof MTETieredTank) {
                return Optional.of(PhysicalBlockInfo.ContainerCategory.DIRECT_STORAGE);
            }
            if (mte instanceof MTEMultiBlockBase) {
                return Optional.of(PhysicalBlockInfo.ContainerCategory.GT_MULTIBLOCK);
            }
            if (mte instanceof MTEBasicMachine) {
                return Optional.of(PhysicalBlockInfo.ContainerCategory.GT_SINGLEBLOCK);
            }
            return Optional.of(PhysicalBlockInfo.ContainerCategory.OTHER_CONTAINER);
        }

        private Optional<DirectStorageRead> readDirectStorage(TileEntity te, Mc1710ItemKeyAdapter keyAdapter) {
            if (!(te instanceof IGregTechTileEntity)) {
                return Optional.empty();
            }
            IMetaTileEntity mte = ((IGregTechTileEntity) te).getMetaTileEntity();
            if (mte == null) {
                return Optional.empty();
            }
            if (mte instanceof MTEDigitalChestBase) {
                List<SlotSnapshot> slots = readDigitalChest((MTEDigitalChestBase) mte, keyAdapter);
                return Optional.of(new DirectStorageRead(slots, Collections.<FluidSlotSnapshot>emptyList()));
            }
            if (mte instanceof MTEDigitalTankBase || mte instanceof MTETieredTank) {
                List<FluidSlotSnapshot> fluids = readDigitalTank((MTEBasicTank) mte, keyAdapter);
                return Optional.of(new DirectStorageRead(Collections.<SlotSnapshot>emptyList(), fluids));
            }
            return Optional.empty();
        }

        private List<SlotSnapshot> readDigitalChest(MTEDigitalChestBase chest, Mc1710ItemKeyAdapter keyAdapter) {
            Map<ItemKey, Long> merged = new LinkedHashMap<ItemKey, Long>();

            ItemStack mainProto = chest.getItemStack();
            long mainCount = chest.getItemCount();
            if (mainCount < 0L || (mainCount > 0L && mainProto == null)) {
                return Collections.singletonList(SlotSnapshot.unknown(0));
            }
            if (mainProto != null && mainCount > 0L) {
                ItemKey key = keyAdapter.fromItemStack(mainProto).orElse(null);
                if (key == null) {
                    return Collections.singletonList(SlotSnapshot.unknown(0));
                }
                merged.put(key, mainCount);
            }

            // Only count physical slots 0 (input) and 1 (output), strictly excluding virtual display slot 2!
            ItemStack[] storedData = chest.getStoredItemData();
            if (storedData != null) {
                int realSlotLimit = Math.min(2, storedData.length);
                for (int i = 0; i < realSlotLimit; i++) {
                    ItemStack st = storedData[i];
                    if (st == null || st.getItem() == null || st.stackSize <= 0) {
                        continue;
                    }
                    ItemKey key = keyAdapter.fromItemStack(st).orElse(null);
                    if (key != null) {
                        long prev = merged.containsKey(key) ? merged.get(key).longValue() : 0L;
                        merged.put(key, Long.valueOf(prev + st.stackSize));
                    }
                }
            }

            List<SlotSnapshot> out = new ArrayList<SlotSnapshot>(merged.size());
            int idx = 0;
            for (Map.Entry<ItemKey, Long> entry : merged.entrySet()) {
                if (entry.getValue().longValue() > 0L) {
                    out.add(SlotSnapshot.occupied(idx++, entry.getKey(), entry.getValue().longValue()));
                }
            }
            return out;
        }

        private List<FluidSlotSnapshot> readDigitalTank(MTEBasicTank tank, Mc1710ItemKeyAdapter keyAdapter) {
            FluidStack found = tank.getDrainableStack();
            long capacity = tank.getCapacity();
            if (capacity < 0L || (found != null && (found.getFluid() == null || found.amount < 0))) {
                return Collections.singletonList(FluidSlotSnapshot.unknown(0));
            }
            if (found == null || found.amount == 0) {
                return Collections.singletonList(FluidSlotSnapshot.empty(0, capacity));
            }
            FluidKey fk = keyAdapter.fromFluidStack(found).orElse(null);
            if (fk == null) {
                return Collections.singletonList(FluidSlotSnapshot.unknown(0));
            }
            return Collections.singletonList(FluidSlotSnapshot.occupied(0, fk, found.amount, capacity));
        }

        private Map<Integer, List<SlotSnapshot>> readCoverChests(
            TileEntity te,
            Mc1710ItemKeyAdapter keyAdapter, java.util.function.IntPredicate visible) {
            if (!(te instanceof ICoverable)) {
                return Collections.emptyMap();
            }
            ICoverable coverable = (ICoverable) te;
            Map<Integer, List<SlotSnapshot>> result = new LinkedHashMap<Integer, List<SlotSnapshot>>();
            for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
                Cover cover = coverable.getCoverAtSide(side);
                if (!(cover instanceof CoverChest) || !visible.test(side.ordinal())) {
                    continue;
                }
                CoverChest holder = (CoverChest) cover;
                IItemHandler handler = holder.getItems();
                int expectedSlots = holder.getSlotCount();
                int actualSlots = handler == null ? 0 : handler.getSlots();
                if (actualSlots <= 0 || actualSlots != expectedSlots) {
                    result.put(side.ordinal(), Collections.singletonList(SlotSnapshot.unknown(0)));
                    continue;
                }
                List<SlotSnapshot> slots = new ArrayList<SlotSnapshot>(actualSlots);
                for (int i = 0; i < actualSlots; i++) {
                    slots.add(keyAdapter.displaySlot(i, handler.getStackInSlot(i)));
                }
                result.put(Integer.valueOf(side.ordinal()), Collections.unmodifiableList(slots));
            }
            return result.isEmpty() ? Collections.<Integer, List<SlotSnapshot>>emptyMap() : Collections.unmodifiableMap(result);
        }
    }
}
