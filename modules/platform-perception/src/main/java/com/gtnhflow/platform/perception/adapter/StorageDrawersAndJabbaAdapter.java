package com.gtnhflow.platform.perception.adapter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

import com.jaquadro.minecraft.storagedrawers.api.storage.IDrawer;
import com.jaquadro.minecraft.storagedrawers.api.storage.IDrawerGroup;
import com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityDrawers;
import mcp.mobius.betterbarrels.common.blocks.IBarrelStorage;
import mcp.mobius.betterbarrels.common.blocks.TileEntityBarrel;

/**
 * Isolated instance-scoped StorageDrawers and JABBA adapter (GTNH 2.9.2), adapted from GTNHRTS
 * {@code StorageDrawerBridge} and {@code UnifiedStorageBridge} without mutable static state.
 *
 * <p>Drawer Controllers and Drawer Slaves are explicitly excluded from direct drawer counting to
 * avoid double-counting individual drawers (specs/platform-perception.md §1 & §3.1).
 */
public final class StorageDrawersAndJabbaAdapter {

    public static final String DRAWERS_ADAPTER_ID = "storage_drawers";
    public static final String JABBA_ADAPTER_ID = "jabba";

    private final Mc1710ItemKeyAdapter keyAdapter;
    private final OptionalBridge<LiveDrawersBridge> drawers =
        new OptionalBridge<>(DRAWERS_ADAPTER_ID, "StorageDrawers", LiveDrawersBridge::new);
    private final OptionalBridge<LiveJabbaBridge> jabba =
        new OptionalBridge<>(JABBA_ADAPTER_ID, "JABBA", LiveJabbaBridge::new);

    public StorageDrawersAndJabbaAdapter(Mc1710ItemKeyAdapter keyAdapter) {
        this.keyAdapter = Objects.requireNonNull(keyAdapter, "keyAdapter");
    }

    public PerceptionAdapterStatus drawersStatus() {
        return drawers.status();
    }

    public PerceptionAdapterStatus jabbaStatus() {
        return jabba.status();
    }

    public boolean isDirectStorageTile(TileEntity te) {
        return drawers.read(live -> live.isIndividualDrawer(te), false)
            || jabba.read(live -> live.isBarrel(te), false);
    }

    Optional<StoragePort> port(TileEntity te) {
        StoragePort drawer = drawers.read(live -> live.port(te), null);
        if (drawer != null) return Optional.of(drawer);
        return jabba.read(live -> live.isBarrel(te)
            ? Optional.of(new StoragePort(StoragePort.Kind.BARREL, null)) : Optional.empty(), Optional.empty());
    }

    public Optional<List<SlotSnapshot>> readDirectSlots(TileEntity te) {
        Optional<List<SlotSnapshot>> slots = drawers.read(
            live -> live.isIndividualDrawer(te) ? Optional.of(live.readDrawerSlots(te, keyAdapter)) : Optional.empty(),
            Optional.empty());
        return slots.isPresent() ? slots : jabba.read(
            live -> live.isBarrel(te) ? Optional.of(live.readBarrelSlots(te, keyAdapter)) : Optional.empty(),
            Optional.empty());
    }

    private static final class LiveDrawersBridge {

        StoragePort port(TileEntity tile) {
            if (!isIndividualDrawer(tile)) return null;
            int side = ((TileEntityDrawers) tile).getDirection();
            return side < 0 || side > 5 ? null : new StoragePort(StoragePort.Kind.DRAWER, BlockFace.values()[side]);
        }

        private LiveDrawersBridge() {
            TileEntityDrawers.class.getName();
            IDrawerGroup.class.getName();
            IDrawer.class.getName();
        }

        private boolean isIndividualDrawer(TileEntity te) {
            if (!(te instanceof TileEntityDrawers)) {
                return false;
            }
            String clsName = te.getClass().getName();
            // Exclude Drawer Controller and Drawer Slave to prevent double-counting individual drawers.
            return !(clsName.contains("Controller") || clsName.contains("Slave"));
        }

        private List<SlotSnapshot> readDrawerSlots(TileEntity te, Mc1710ItemKeyAdapter keyAdapter) {
            IDrawerGroup group = (IDrawerGroup) te;
            int count = group.getDrawerCount();
            List<SlotSnapshot> slots = new ArrayList<SlotSnapshot>(Math.max(0, count));
            for (int i = 0; i < count; i++) {
                if (!group.isDrawerEnabled(i)) {
                    continue;
                }
                IDrawer drawer = group.getDrawer(i);
                if (drawer == null || drawer.isEmpty()) {
                    slots.add(SlotSnapshot.empty(i));
                    continue;
                }
                ItemStack proto = drawer.getStoredItemPrototype();
                long stored = drawer.getStoredItemCount();
                if (drawer.isVendingUnlimited() || stored < 0L) {
                    slots.add(SlotSnapshot.unknown(i));
                    continue;
                }
                if (proto == null || proto.getItem() == null) {
                    slots.add(SlotSnapshot.empty(i));
                    continue;
                }
                ItemKey key = keyAdapter.fromItemStack(proto).orElse(null);
                if (key == null) {
                    slots.add(SlotSnapshot.unknown(i));
                } else if (stored <= 0L) {
                    slots.add(SlotSnapshot.zeroQuantity(i, key));
                } else {
                    slots.add(SlotSnapshot.occupied(i, key, stored));
                }
            }
            return Collections.unmodifiableList(slots);
        }
    }

    private static final class LiveJabbaBridge {

        private LiveJabbaBridge() {
            IBarrelStorage.class.getName();
            TileEntityBarrel.class.getName();
        }

        private boolean isBarrel(TileEntity te) {
            return te instanceof TileEntityBarrel;
        }

        private List<SlotSnapshot> readBarrelSlots(TileEntity te, Mc1710ItemKeyAdapter keyAdapter) {
            IBarrelStorage storage = ((TileEntityBarrel) te).getStorage();
            if (storage == null || storage.isCreative() || ((TileEntityBarrel) te).getLinked()) {
                // A linked barrel does not establish an independent local stock.
                return Collections.singletonList(SlotSnapshot.unknown(0));
            }
            ItemStack proto = storage.getItem();
            long amount = storage.getAmount();
            if (amount < 0L) {
                return Collections.singletonList(SlotSnapshot.unknown(0));
            }
            if (proto == null || proto.getItem() == null) {
                return Collections.singletonList(SlotSnapshot.empty(0));
            }
            ItemKey key = keyAdapter.fromItemStack(proto).orElse(null);
            if (key == null) {
                return Collections.singletonList(SlotSnapshot.unknown(0));
            }
            if (amount <= 0L) {
                return Collections.singletonList(SlotSnapshot.zeroQuantity(0, key));
            }
            return Collections.singletonList(SlotSnapshot.occupied(0, key, amount));
        }
    }
}
