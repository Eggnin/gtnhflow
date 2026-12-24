package com.gtnhflow.platform.perception.adapter;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.Slot;
import net.minecraft.tileentity.TileEntity;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.perception.WorldPerceptionService;

/** GTNHRTS ContainerSlotAdapter's source/player split, restricted to the verified 6.1.13 layout. */
final class IronChestWindowAdapter {

    private final OptionalBridge<Reader> bridge = new OptionalBridge<>("iron_chest_window", "IronChest", Reader::new);

    PerceptionAdapterStatus status() {
        return bridge.status();
    }

    void sample(Minecraft client, WorldPerceptionService service, Mc1710ItemKeyAdapter keys) {
        bridge.read(reader -> {
            reader.sample(client, service, keys);
            return true;
        }, false);
    }

    private static final class Reader {
        private final Class<? extends Container> windowClass;
        private final VisibleInventoryWindow visible = new VisibleInventoryWindow();
        private WeakReference<Container> previous = new WeakReference<>(null);
        private int delay;

        Reader() {
            try {
                windowClass = Class.forName("cpw.mods.ironchest.ContainerIronChest", false, getClass().getClassLoader())
                    .asSubclass(Container.class);
            } catch (ClassNotFoundException ex) {
                throw new IllegalStateException("缺少铁箱窗口类型", ex);
            }
        }

        void sample(Minecraft client, WorldPerceptionService service, Mc1710ItemKeyAdapter keys) {
            Container window = VisibleInventoryWindow.foreground(client);
            if (window == null || window.getClass() != windowClass) return;
            if (window == previous.get() && delay-- > 0) return;
            previous = new WeakReference<>(window);
            delay = 9;

            IInventory source = chestInventory(window.inventorySlots, client.thePlayer.inventory);
            if (!(source instanceof TileEntity) || !LocalStorageTypes.ironChest(source.getClass().getName())) return;
            TargetRef target = visible.authorizedTarget(client, service, window, (TileEntity) source);
            if (target == null) return;
            int size = source.getSizeInventory();
            List<SlotSnapshot> rows = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                rows.add(keys.displaySlot(i, source.getStackInSlot(i)));
            }
            // The client may still be waiting for its first server update.
            if (rows.stream().noneMatch(row -> row.count() > 0)) rows = Collections.singletonList(SlotSnapshot.unknown(0));
            service.ingestVisibleInventory(target, rows, Collections.emptyList());
        }
    }

    /** Check slot owners and mapping without touching either inventory's contents. */
    static IInventory chestInventory(List<?> slots, IInventory player) {
        int size = slots.size() - 36;
        if (size <= 0 || player == null || !(slots.get(0) instanceof Slot)) return null;
        IInventory chest = ((Slot) slots.get(0)).inventory;
        if (chest == null || chest == player || chest.getSizeInventory() != size) return null;
        for (int i = 0; i < slots.size(); i++) {
            if (!(slots.get(i) instanceof Slot)) return null;
            Slot slot = (Slot) slots.get(i);
            if (slot.slotNumber != i || slot.inventory != (i < size ? chest : player)
                || slot.getSlotIndex() != (i < size ? i : (i - size + 9) % 36)) return null;
        }
        return chest;
    }
}
