package com.gtnhflow.platform.motor.adapter;

import java.lang.reflect.Field;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.platform.motor.container.WindowTransport;

import appeng.api.AEApi;
import appeng.api.features.IWirelessTermHandler;
import appeng.api.implementations.tiles.IMEChest;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;
import appeng.client.gui.implementations.GuiMEMonitorable;
import appeng.client.me.ItemRepo;
import appeng.container.implementations.ContainerMEMonitorable;
import appeng.core.sync.network.NetworkHandler;
import appeng.core.sync.packets.PacketMonitorableAction;
import appeng.helpers.MonitorableAction;
import appeng.helpers.WirelessTerminalGuiObject;
import appeng.parts.reporting.AbstractPartTerminal;
import appeng.tile.networking.TileCableBus;
import appeng.util.item.FluidList;
import appeng.util.item.IAEStackList;
import appeng.util.item.ItemList;

/**
 * Pinned AE2 protocol. Real stack selection follows GTNHRTS UnifiedStorageBridge; PICKUP_SINGLE
 * goes to the cursor, never directly to the backpack. Only the server may update that cursor.
 */
final class TerminalWindow {

    static final String TYPE = "appeng.container.implementations.ContainerMEMonitorable";

    private final Function<ItemStack, Optional<ItemKey>> keys;
    private final ItemKey requested;
    private final long units;
    private final int selected;
    private final ItemStack terminal;
    private IAEStack<?> target;
    private final CarrierFill fill;
    private final Map<IAEItemStack, Boolean> decoded = new IdentityHashMap<>();

    TerminalWindow(Function<ItemStack, Optional<ItemKey>> keys, EntityClientPlayerMP player, StoragePort port,
        ItemKey requested, long units, CarrierFill fill) {
        this.keys = keys;
        this.requested = requested;
        this.units = units;
        this.fill = fill;
        selected = port.kind() == StoragePort.Kind.HANDHELD ? player.inventory.currentItem : -1;
        terminal = selected < 0 ? null
            : player.getHeldItem()
                .copy();
    }

    static boolean type(String name) {
        return TYPE.equals(name) || "appeng.container.implementations.ContainerCraftingTerm".equals(name)
            || "net.p455w0rd.wirelesscraftingterminal.common.container.ContainerWirelessCraftingTerminal".equals(name);
    }

    static boolean supportedHand(ItemStack stack) {
        if (stack == null || stack.getItem() == null || stack.stackSize != 1) return false;
        String name = stack.getItem()
            .getClass()
            .getName();
        return "appeng.items.tools.powered.ToolWirelessTerminal".equals(name)
            || "net.p455w0rd.wirelesscraftingterminal.items.ItemWirelessCraftingTerminal".equals(name)
            || "com.glodblock.github.common.item.ItemWirelessUltraTerminal".equals(name);
    }

    private boolean sameTerminal(ItemStack stack) {
        if (!supportedHand(stack) || !terminal.isItemEqual(stack)) return false;
        IWirelessTermHandler handler = AEApi.instance()
            .registries()
            .wireless()
            .getWirelessTerminalHandler(stack);
        if (handler == null) return false;
        String link = handler.getEncryptionKey(terminal);
        return link != null && !link.isEmpty() && link.equals(handler.getEncryptionKey(stack));
    }

    boolean matches(EntityClientPlayerMP player, GuiContainer gui, TileEntity tile, StoragePort port) {
        if (!(gui instanceof GuiMEMonitorable) || !(gui.inventorySlots instanceof ContainerMEMonitorable)
            || !type(
                gui.inventorySlots.getClass()
                    .getName()))
            return false;
        Object host = ((ContainerMEMonitorable) gui.inventorySlots).getTarget();
        if (selected >= 0) {
            if (!(host instanceof WirelessTerminalGuiObject)) return false;
            WirelessTerminalGuiObject held = (WirelessTerminalGuiObject) host;
            return player.inventory.currentItem == selected && held.getInventorySlot() == selected
                && sameTerminal(held.getItemStack())
                && sameTerminal(player.getHeldItem());
        }
        if (host instanceof IMEChest) return host == tile;
        if (!(host instanceof AbstractPartTerminal) || !(tile instanceof TileCableBus)
            || !port.face()
                .isPresent()) {
            return false;
        }
        AbstractPartTerminal part = (AbstractPartTerminal) host;
        ForgeDirection side = ForgeDirection.getOrientation(
            port.face()
                .get()
                .ordinal());
        return part.getTile() == tile && part.getSide() == side && ((TileCableBus) tile).getPart(side) == part;
    }

    /** Never use search results, pins, a fabricated item stack or a network total to acknowledge delivery. */
    boolean ready(GuiContainer gui) {
        ContainerMEMonitorable container = (ContainerMEMonitorable) gui.inventorySlots;
        if (!container.isPowered()) return false;
        if (target != null) return true;
        try {
            ItemRepo repo = (ItemRepo) field(GuiMEMonitorable.class, "repo", ItemRepo.class, gui);
            // The background GUI never receives updateScreen(). Mirror only its server power flag.
            repo.setPowered(container.isPowered());
            if (!repo.hasPower()) return false;
            int budget = 256;
            Object rows = field(ItemRepo.class, "list", IItemList.class, repo);
            Map<?, ?> channels = (Map<?, ?>) field(IAEStackList.class, "lists", Map.class, rows);
            for (Object channel : channels.values()) {
                if (fill != null) {
                    if (!(channel instanceof FluidList)) continue;
                    for (Object raw : (Set<?>) field(FluidList.class, "records", Set.class, channel)) {
                        IAEFluidStack stack = (IAEFluidStack) raw;
                        if (stack.getFluid() != null && stack.getStackSize() >= units
                            && !stack.hasTagCompound()
                            && fill.fluid()
                                .registryName()
                                .equals(
                                    stack.getFluid()
                                        .getName())) {
                            target = stack.copy()
                                .setStackSize(units);
                            return true;
                        }
                    }
                    continue;
                }
                if (!(channel instanceof ItemList)) continue;
                for (Object raw : (Set<?>) field(ItemList.class, "setRecords", Set.class, channel)) {
                    IAEItemStack stack = (IAEItemStack) raw;
                    if (stack.getStackSize() < units) continue;
                    Boolean matches = decoded.get(stack);
                    if (matches == null) {
                        if (budget-- <= 0) return false;
                        matches = keys.apply(stack.getItemStack())
                            .filter(requested::equals)
                            .isPresent();
                        decoded.put(stack, matches);
                    }
                    if (matches) {
                        target = stack.copy();
                        decoded.clear();
                        return true;
                    }
                }
            }
            return false;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("终端列表接口与已核验版本不一致", ex);
        }
    }

    private static Object field(Class<?> owner, String name, Class<?> type, Object instance)
        throws ReflectiveOperationException {
        Field member = owner.getDeclaredField(name);
        if (!type.isAssignableFrom(member.getType())) throw new IllegalStateException("终端库存字段类型不符");
        member.setAccessible(true);
        return member.get(instance);
    }

    boolean canTakeOne(GuiContainer gui, ItemKey item, ItemStack cursor) {
        if (target == null || fill != null
            || !requested.equals(item)
            || !((ContainerMEMonitorable) gui.inventorySlots).isPowered()) return false;
        return cursor == null || cursor.stackSize < Math.min(cursor.getMaxStackSize(), 64) && keys.apply(cursor)
            .filter(item::equals)
            .isPresent();
    }

    boolean selectedCarrier(int index, ItemKey item) {
        return fill != null && fill.slot() == index
            && index != selected
            && fill.empty()
                .equals(item);
    }

    boolean canFill(GuiContainer gui, ItemStack cursor, Map<String, String> params) {
        return fill != null && target instanceof IAEFluidStack
            && cursor != null
            && cursor.stackSize == 1
            && ((ContainerMEMonitorable) gui.inventorySlots).isPowered()
            && keys.apply(cursor)
                .filter(fill.empty()::equals)
                .isPresent()
            && FluidTransferVerifier.matches(fill, FluidTransferVerifier.parse(params));
    }

    void fill(GuiContainer gui, ItemStack cursor, Map<String, String> params) {
        if (!canFill(gui, cursor, params)) throw new WindowTransport.NotSent("终端装液条件变化");
        ContainerMEMonitorable monitor = (ContainerMEMonitorable) gui.inventorySlots;
        monitor.setTargetStack(target);
        if (!target.equals(monitor.getTargetStack())) throw new WindowTransport.NotSent("未选中目标流体");
        NetworkHandler.instance.sendToServer(new PacketMonitorableAction(MonitorableAction.FILL_SINGLE_CONTAINER, -1));
    }

    void take(GuiContainer gui, ItemKey item, ItemStack cursor) {
        if (!canTakeOne(gui, item, cursor)) throw new WindowTransport.NotSent("当前终端、物品或临时持物不匹配");
        ContainerMEMonitorable monitor = (ContainerMEMonitorable) gui.inventorySlots;
        monitor.setTargetStack(target);
        if (!target.equals(monitor.getTargetStack())) throw new WindowTransport.NotSent("终端未选中指定物品");
        NetworkHandler.instance.sendToServer(new PacketMonitorableAction(MonitorableAction.PICKUP_SINGLE, -1));
    }
}
