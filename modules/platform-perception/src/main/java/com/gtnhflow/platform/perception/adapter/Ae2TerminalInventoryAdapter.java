package com.gtnhflow.platform.perception.adapter;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.perception.WorldPerceptionService;

import appeng.api.implementations.tiles.IMEChest;
import appeng.helpers.WirelessTerminalGuiObject;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.client.gui.implementations.GuiMEMonitorable;
import appeng.client.me.ItemRepo;
import appeng.container.implementations.ContainerMEMonitorable;
import appeng.parts.reporting.AbstractPartTerminal;
import appeng.tile.networking.TileCableBus;
import appeng.util.item.FluidList;
import appeng.util.item.IAEStackList;
import appeng.util.item.ItemList;

/**
 * Passive wired inventory, adapted from GTNHRTS 08c8fb45 UnifiedStorageBridge.openedTerminal
 * and readOpenAe2GuiRepo (LGPL-3.0, see docs/storage.md). Only the actual foreground container
 * can identify its source. No crosshair fallback, synthetic targets or network requests.
 */
final class Ae2TerminalInventoryAdapter {

    private final OptionalBridge<Live> bridge =
        new OptionalBridge<>("ae2_terminal_inventory", "appliedenergistics2", Live::new);

    PerceptionAdapterStatus status() {
        return bridge.status();
    }

    void discard() {
        bridge.read(live -> {
            live.stock.reset();
            return true;
        }, false);
    }

    void sample(Minecraft client, WorldPerceptionService service, Ae2PerceptionAdapter hosts,
        Mc1710ItemKeyAdapter keys) {
        bridge.read(live -> {
            live.sample(client, service, hosts, keys);
            return true;
        }, false);
    }

    private static final class Live {

        // rv3-beta-1104: the public IItemList iterators remove records in hasNext(). Bind only
        // these exact read-only paths. Never enumerate unrelated fields or use filtered UI rows.
        private final Field repository = field(GuiMEMonitorable.class, "repo", ItemRepo.class);
        private final Field list = field(ItemRepo.class, "list", IItemList.class);
        private final Field channels = field(IAEStackList.class, "lists", Map.class);
        private final Field items = field(ItemList.class, "setRecords", Set.class);
        private final Field fluids = field(FluidList.class, "records", Set.class);

        private final Ae2TerminalStock stock = new Ae2TerminalStock();
        private final VisibleInventoryWindow visible = new VisibleInventoryWindow();

        private void sample(Minecraft client, WorldPerceptionService service, Ae2PerceptionAdapter hosts,
            Mc1710ItemKeyAdapter keys) {
            Container window = VisibleInventoryWindow.foreground(client);
            if (!(window instanceof ContainerMEMonitorable) || !(client.currentScreen instanceof GuiMEMonitorable)) {
                stock.reset();
                return;
            }
            ContainerMEMonitorable monitor = (ContainerMEMonitorable) window;
            TargetRef target = resolveWindow(client, service, hosts, monitor);
            if (target == null) {
                stock.reset();
                return;
            }
            if (!stock.due(window)) return;

            BiConsumer<List<SlotSnapshot>, List<FluidSlotSnapshot>> publish = (itemRows, fluidRows) -> {
                if (!service.ingestVisibleInventory(target, itemRows, fluidRows).isPresent()) stock.reset();
            };
            ItemRepo repo = (ItemRepo) read(repository, client.currentScreen);
            // Shift pauses sorting of the rendered view only. The backing rows still update.
            if (!monitor.isPowered() || !repo.hasPower()) {
                stock.unavailable(publish);
                return;
            }
            readStock(repo, keys, publish);
        }

        private TargetRef resolveWindow(Minecraft client, WorldPerceptionService service,
            Ae2PerceptionAdapter hosts, ContainerMEMonitorable monitor) {
            if (monitor.getTarget() instanceof WirelessTerminalGuiObject) {
                WirelessTerminalGuiObject terminal = (WirelessTerminalGuiObject)monitor.getTarget();
                if (terminal.getInventorySlot() != client.thePlayer.inventory.currentItem
                    || !HandheldStorage.sameLink(terminal.getItemStack(), client.thePlayer.getHeldItem())) return null;
                return service.heldStorageTarget().filter(ref -> visible.matches(monitor, monitor.windowId, ref)
                    && service.evaluateSpatialAccess(ref, com.gtnhflow.api.publicapi.action.AccessCapability.VIEW).allowed())
                    .orElse(null);
            }
            TileEntity tile = attachedTile(monitor.getTarget());
            return hosts.isTerminalHost(tile) ? visible.authorizedTarget(client, service, monitor, tile) : null;
        }

        private static TileEntity attachedTile(Object target) {
            if (target instanceof IMEChest && target instanceof TileEntity) return (TileEntity) target;
            if (!(target instanceof AbstractPartTerminal)) return null;
            AbstractPartTerminal part = (AbstractPartTerminal) target;
            TileEntity tile = part.getTile();
            ForgeDirection side = part.getSide();
            if (!(tile instanceof TileCableBus) || side == null || side == ForgeDirection.UNKNOWN
                || ((TileCableBus) tile).getPart(side) != part) return null;
            return tile;
        }

        @SuppressWarnings("unchecked")
        private void readStock(ItemRepo repo, Mc1710ItemKeyAdapter keys,
            BiConsumer<List<SlotSnapshot>, List<FluidSlotSnapshot>> publish) {
            Map<?, ?> lists = (Map<?, ?>) read(channels, read(list, repo));
            Set<IAEItemStack> itemRows = null;
            Set<IAEFluidStack> fluidRows = null;
            for (Object channel : lists.values()) {
                if (channel instanceof ItemList) {
                    itemRows = (Set<IAEItemStack>) read(items, channel);
                } else if (channel instanceof FluidList) {
                    fluidRows = (Set<IAEFluidStack>) read(fluids, channel);
                }
            }
            if (itemRows == null || fluidRows == null) {
                throw new IllegalStateException("终端未提供预期的物品或流体列表");
            }
            stock.sample(itemRows, fluidRows,
                stack -> keys.fromItemStack(stack.getItemStack()),
                stack -> keys.fromFluidStack(stack.getFluidStack()), publish);
        }

        private static Field field(Class<?> owner, String name, Class<?> expected) {
            try {
                Field member = owner.getDeclaredField(name);
                if (Modifier.isStatic(member.getModifiers()) || !expected.isAssignableFrom(member.getType())) {
                    throw new IllegalStateException("终端字段类型不匹配 " + name);
                }
                member.setAccessible(true);
                return member;
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("缺少终端库存字段 " + name, ex);
            }
        }

        private static Object read(Field field, Object source) {
            try {
                return field.get(source);
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException("无法读取终端库存 " + field.getName(), ex);
            }
        }
    }
}
