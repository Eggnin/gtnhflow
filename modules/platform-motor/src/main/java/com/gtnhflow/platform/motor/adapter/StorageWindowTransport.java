package com.gtnhflow.platform.motor.adapter;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.gui.inventory.GuiChest;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerChest;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.client.C0BPacketEntityAction;
import net.minecraft.network.play.client.C0EPacketClickWindow;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.WindowPresentation;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.container.AtomicExecutionCoordinator;
import com.gtnhflow.platform.motor.container.ChestOpenSequence;
import com.gtnhflow.platform.motor.container.WindowLayout;
import com.gtnhflow.platform.motor.container.WindowTransport;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.eventhandler.Event;

/**
 * Client-thread bound inventory transport. Uses the container actually created by Forge,
 * never an inventory reconstructed from a display. Adapted from GTNHRTS HeadlessContainerHelper
 * and ContainerSlotAdapter (LGPL-3.0, see docs/storage.md).
 */
final class StorageWindowTransport implements WindowTransport, WindowPresentation<GuiContainer> {

    private static final String TYPE = "cpw.mods.ironchest.ContainerIronChest";
    private static final String GUI = "cpw.mods.ironchest.client.GUIChest";
    private final Thread thread = Thread.currentThread();
    private final NativeBlockTransfers access;
    private final boolean mappedWindows;
    private final Function<ItemStack, Optional<ItemKey>> keys;
    private VanillaChestBinding vanilla;
    private TargetRef target;
    private StoragePort port;
    private boolean ordinarySlots;
    private WindowLayout layout;
    private String expectedType;
    private int initialId;
    private TerminalWindow terminal;
    private Map<Integer, Integer> backing = Collections.emptyMap();
    private ItemKey wanted;
    private long units;
    private TileEntity source;
    private EntityClientPlayerMP player;
    private GuiContainer screen;
    private boolean displayed;
    private boolean silent;
    private boolean sending;
    private boolean restore;

    StorageWindowTransport(NativeBlockTransfers access, Function<ItemStack, Optional<ItemKey>> keys, boolean mappedWindows) {
        this.access = access;
        this.keys = keys;
        this.mappedWindows = mappedWindows;
    }

    private Minecraft client() {
        if (thread != Thread.currentThread()) throw new IllegalStateException("容器只能在客户端主线程操作");
        return Minecraft.getMinecraft();
    }

    static TileEntity loaded(Minecraft mc, BlockPos3 pos) {
        if (mc == null || mc.theWorld == null || mc.thePlayer == null || mc.thePlayer.worldObj != mc.theWorld)
            return null;
        Chunk chunk = mc.theWorld.getChunkProvider()
            .provideChunk(pos.x() >> 4, pos.z() >> 4);
        if (chunk == null || !chunk.isChunkLoaded
            || chunk.isEmpty()
            || chunk.xPosition != pos.x() >> 4
            || chunk.zPosition != pos.z() >> 4) return null;
        TileEntity tile = mc.theWorld.getTileEntity(pos.x(), pos.y(), pos.z());
        return tile != null && !tile.isInvalid() && tile.getWorldObj() == mc.theWorld ? tile : null;
    }

    @Override
    public boolean supports(ActionKind kind, TargetRef target, Map<String, String> params) {
        Minecraft mc = client();
        if (mc.thePlayer == null || mc.thePlayer.dimension != target.dimensionId()
            .value()) return false;
        if (kind != ActionKind.OPEN_CONTAINER) {
            return silent && !restore && screen != null && matches(screen.inventorySlots.windowId, target);
        }
        if (ordinary(params)) {
            return mappedWindows && player == null && mc.currentScreen == null && mc.inGameHasFocus
                && !mc.thePlayer.isSneaking() && !mc.thePlayer.capabilities.isCreativeMode
                && mc.thePlayer.openContainer == mc.thePlayer.inventoryContainer && mc.thePlayer.getHeldItem() == null
                && !target.endpointId().isPresent() && "machine".equals(target.resourceKey().namespace())
                && Loader.isModLoaded("gregtech") && ModularWindowLayout.supports(loaded(mc, target.position()));
        }
        if (access == null) return false;
        StoragePort route = access.port(target)
            .orElse(null);
        if (route == null || !route.kind()
            .name()
            .equals(params.get("storagePort"))
            || player != null
            || mc.currentScreen != null
            || !mc.inGameHasFocus
            || mc.thePlayer.isSneaking()
            || mc.thePlayer.openContainer != mc.thePlayer.inventoryContainer
            || mc.thePlayer.capabilities.isCreativeMode
            || route.face()
                .isPresent()
                && !route.face()
                    .get()
                    .name()
                    .equals(params.get("interactFace")))
            return false;
        String type = params.get(MotorParameterKeys.EXPECTED_CONTAINER_TYPE);
        if (route.kind() == StoragePort.Kind.HANDHELD) {
            return terminalEnabled() && TerminalWindow.TYPE.equals(type)
                && TerminalWindow.supportedHand(mc.thePlayer.getHeldItem());
        }
        TileEntity tile = loaded(mc, target.position());
        if (tile == null || mc.thePlayer.getHeldItem() != null && route.kind() != StoragePort.Kind.TANK_WINDOW)
            return false;
        switch (route.kind()) {
            case LOCAL_CHEST:
                return version("IronChest", "6.1.13") && TYPE.equals(type)
                    && tile instanceof IInventory
                    && tile.getClass()
                        .getName()
                        .startsWith("cpw.mods.ironchest.TileEntity")
                    && !mc.theWorld.isSideSolid(tile.xCoord, tile.yCoord + 1, tile.zCoord, ForgeDirection.DOWN);
            case CHEST:
                return ContainerChest.class.getName().equals(type) && tile.getClass() == TileEntityChest.class
                    && ((TileEntityChest) tile).numPlayersUsing == 0;
            case TERMINAL:
                return terminalEnabled() && TerminalWindow.TYPE.equals(type);
            case OUTPUT:
                return "com.gtnewhorizons.modularui.common.internal.wrapper.ModularUIContainer".equals(type)
                    && Loader.isModLoaded("gregtech");
            case COVER:
            case TANK_WINDOW:
                if (route.kind() == StoragePort.Kind.TANK_WINDOW && !access.matchesCarrier(params)) return false;
                return "com.cleanroommc.modularui.screen.ModularContainer".equals(type)
                    && Loader.isModLoaded("gregtech");
            default:
                return false;
        }
    }

    private static boolean ordinary(Map<String, String> params) {
        return "MAPPED_SLOTS".equals(params.get("windowMode"))
            && VisibleWindowSource.TYPE.equals(params.get(MotorParameterKeys.EXPECTED_CONTAINER_TYPE))
            && !params.containsKey("storagePort") && !params.containsKey(MotorParameterKeys.ADAPTER_ID);
    }

    private static boolean version(String modId, String version) {
        ModContainer mod = Loader.instance()
            .getIndexedModList()
            .get(modId);
        return mod != null && version.equals(mod.getVersion());
    }

    static boolean terminalEnabled() {
        return version("appliedenergistics2", "rv3-beta-1104-GTNH");
    }

    @Override
    public void prepareOpen(TargetRef target, Map<String, String> parameters) {
        if (!supports(ActionKind.OPEN_CONTAINER, target, parameters)) throw new NotSent("来源接口已变化");
        this.target = target;
        expectedType = parameters.get(MotorParameterKeys.EXPECTED_CONTAINER_TYPE);
        ordinarySlots = ordinary(parameters);
        if (ordinarySlots) return;
        port = access.port(target)
            .orElseThrow(() -> new NotSent("存储接口已变化"));
        if (port.kind() == StoragePort.Kind.TERMINAL || port.kind() == StoragePort.Kind.HANDHELD) {
            wanted = AtomicExecutionCoordinator.parseItemKey(parameters);
            units = Long.parseLong(parameters.get(MotorParameterKeys.EXPECTED_DELTA_UNITS));
            if (wanted == null || units <= 0) throw new NotSent("终端必须指定精确物品");
            terminal = new TerminalWindow(
                keys,
                client().thePlayer,
                port,
                wanted,
                units,
                FluidTransferVerifier.parse(parameters));
        }
    }

    void open(BlockPos3 pos, BlockFace face) {
        Minecraft mc = client();
        EntityClientPlayerMP current = mc.thePlayer;
        if ((!ordinarySlots && port == null) || !target.position()
            .equals(pos)) throw new NotSent("没有已核实的开窗入口");
        if (!ordinarySlots && port.kind() == StoragePort.Kind.HANDHELD) {
            if (current.isSneaking() || !TerminalWindow.supportedHand(current.getHeldItem())
                || !access.port(target)
                    .filter(port::equals)
                    .isPresent())
                throw new NotSent("手持终端已变化");
            player = current;
            sending = true;
            try {
                mc.playerController.sendUseItem(current, mc.theWorld, current.getHeldItem());
            } finally {
                sending = false;
            }
            return;
        }
        TileEntity tile = loaded(mc, pos);
        boolean tank = !ordinarySlots && port.kind() == StoragePort.Kind.TANK_WINDOW;
        ItemStack hand = current.getHeldItem();
        if (source != null || tile == null
            || hand != null && !tank
            || current.isSneaking()
            || current.openContainer != current.inventoryContainer
            || mc.currentScreen != null) {
            throw new WindowTransport.NotSent("开箱条件已变化");
        }
        int side = face.ordinal();
        Vec3 inside = Vec3.createVectorHelper(
            pos.x() + 0.5 + face.dx() * 0.25,
            pos.y() + 0.5 + face.dy() * 0.25,
            pos.z() + 0.5 + face.dz() * 0.25);
        MovingObjectPosition ray = mc.theWorld.rayTraceBlocks(current.getPosition(1.0F), inside, false);
        if (ray == null || ray.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK
            || ray.hitVec == null
            || ray.sideHit != side
            || ray.blockX != pos.x()
            || ray.blockY != pos.y()
            || ray.blockZ != pos.z()
            || ray.hitVec.distanceTo(current.getPosition(1.0F)) > mc.playerController.getBlockReachDistance()) {
            throw new WindowTransport.NotSent("开箱前视线或触距变化");
        }
        PlayerInteractEvent event = ForgeEventFactory.onPlayerInteract(
            current,
            PlayerInteractEvent.Action.RIGHT_CLICK_BLOCK,
            pos.x(),
            pos.y(),
            pos.z(),
            side,
            mc.theWorld);
        if (event.isCanceled() || event.useBlock == Event.Result.DENY
            || loaded(mc, pos) != tile
            || mc.thePlayer != current
            || current.getHeldItem() != hand
            || current.inventory.getItemStack() != null
            || current.openContainer != current.inventoryContainer
            || mc.currentScreen != null) {
            throw new WindowTransport.NotSent("交互被取消或目标已变化");
        }
        if (!ordinarySlots && port.kind() == StoragePort.Kind.CHEST) {
            vanilla = VanillaChestBinding.prepare(mc, tile, target, face);
            if (vanilla == null) throw new NotSent("箱体已被打开、替换或大箱两半无法核实");
        }
        source = tile;
        player = current;
        boolean cover = !ordinarySlots && port.kind() == StoragePort.Kind.COVER;
        sending = true;
        try {
            if (cover) current.sendQueue.addToSendQueue(new C0BPacketEntityAction(current, 1));
            mc.playerController
                .onPlayerRightClick(current, mc.theWorld, hand, pos.x(), pos.y(), pos.z(), side, ray.hitVec);
        } finally {
            sending = false;
            if (cover) current.sendQueue.addToSendQueue(new C0BPacketEntityAction(current, 2));
        }
    }

    @Override
    public boolean sending() {
        return sending;
    }

    @Override
    public boolean observeDisplay(ContainerWindowEvent event) {
        if (player == null || displayed || restore || screen != null || client().currentScreen != null
            || event.windowId() < 0
            || event.windowId() > 100
            || !expectedType.equals(verifiedType(event.containerTypeName()))
            || event.targetPosition()
                .isPresent())
            return false;
        initialId = event.windowId();
        displayed = true;
        return true;
    }

    /**
     * Adapted from GTNHRTS HeadlessContainerHelper.onGuiOpen. The caller is still inside
     * displayGuiScreen, before Minecraft assigns currentScreen or releases the mouse.
     * The original container must receive the server id after this method returns.
     */
    @Override
    public boolean hold(GuiContainer candidate) {
        Minecraft mc = client();
        if (!displayed || silent || restore || screen != null || candidate == null || mc.currentScreen != null
            || !mc.inGameHasFocus || player == null || mc.thePlayer != player || player.worldObj != mc.theWorld
            || player.inventory.getItemStack() != null || target == null || player.dimension != target.dimensionId().value()
            || source != null && loaded(mc, target.position()) != source
            || !ordinarySlots && !access.port(target).filter(port::equals).isPresent()) return false;
        Container incoming = candidate.inventorySlots;
        if (incoming == null || incoming == player.inventoryContainer || incoming.windowId != initialId
            || player.openContainer != player.inventoryContainer && player.openContainer != incoming
            || !expectedType.equals(verifiedType(incoming.getClass().getName()))
            || !expectedScreen(candidate, incoming)) return false;

        ScaledResolution resolution = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
        candidate.mc = mc;
        candidate.width = resolution.getScaledWidth();
        candidate.height = resolution.getScaledHeight();
        // Vanilla normally attaches this in GuiContainer.initGui. MUI1 also needs its widget
        // handshake, but a terminal's normal initGui would take keyboard focus and edit search state.
        Container previous = player.openContainer;
        EntityClientPlayerMP owner = player;
        boolean attached = false;
        try {
            owner.openContainer = incoming;
            if (machine() && !ordinarySlots && port.kind() == StoragePort.Kind.OUTPUT) candidate.initGui();
            if (owner != player || owner != mc.thePlayer || mc.currentScreen != null || !displayed
                || owner.openContainer != incoming || candidate.inventorySlots != incoming) return false;
            screen = candidate;
            attached = true;
            return true;
        } finally {
            if (!attached && owner.openContainer == incoming) owner.openContainer = previous;
        }
    }

    private boolean expectedScreen(GuiContainer candidate, Container incoming) {
        if (vanilla != null) {
            if (candidate.getClass() != GuiChest.class || incoming.getClass() != ContainerChest.class) return false;
            IInventory inventory = ((ContainerChest) incoming).getLowerChestInventory();
            return inventory != null && vanilla.opening().awaitingWindow(inventory.getSizeInventory())
                && validLayout(incoming, inventory, player.inventory, incoming.inventorySlots.size());
        }
        if (terminal != null) return terminal.matches(player, candidate, source, port);
        if (machine()) return MachineStorageWindow.acceptsScreen(candidate, source, player, port);
        return port.kind() == StoragePort.Kind.LOCAL_CHEST && GUI.equals(candidate.getClass().getName())
            && validLayout(incoming, source, player.inventory, incoming.inventorySlots.size());
    }

    @Override
    public GuiContainer inventoryReceiver() {
        Minecraft mc = client();
        if (terminal == null || screen == null || restore || !displayed || player == null || mc.thePlayer != player
            || mc.currentScreen != null || mc.theWorld != player.worldObj || player.openContainer != screen.inventorySlots
            || player.openContainer.windowId <= 0 || player.openContainer.windowId > 100
            || initialId > 0 && player.openContainer.windowId != initialId
            || !access.port(target).filter(port::equals).isPresent()
            || source != null && loaded(mc, target.position()) != source
            || !terminal.matches(player, screen, source, port)) return null;
        return screen;
    }

    @Override
    public ChestOpenSequence chestOpening() {
        return vanilla == null ? null : vanilla.opening();
    }

    @Override
    public boolean captureChestWindow(int id) {
        Minecraft mc = client();
        if (vanilla == null || !displayed || restore || player != mc.thePlayer || player == null
            || mc.currentScreen != null || screen == null || screen.getClass() != GuiChest.class
            || player.openContainer == null || player.openContainer.getClass() != ContainerChest.class
            || player.openContainer.windowId != id || screen.inventorySlots != player.openContainer
            || loaded(mc, target.position()) != source
            || !access.port(target).filter(port::equals).isPresent()) return false;
        return true;
    }

    @Override
    public Optional<ContainerWindowEvent> identify(int id, int count, long now) {
        Minecraft mc = client();
        if (!displayed || restore
            || player == null
            || player != mc.thePlayer
            || id <= 0
            || id > 100
            || player.openContainer == null
            || player.openContainer.windowId != id
            || (initialId > 0 && initialId != id)
            || player.openContainer.inventorySlots.size() != count
            || !expectedType.equals(
                verifiedType(
                    player.openContainer.getClass()
                        .getName())))
            return Optional.empty();
        if (screen == null || mc.currentScreen != null) return Optional.empty();
        if (!current(id)) return Optional.empty();
        initialId = id;
        BlockPos3 actual = source == null ? target.position()
            : new BlockPos3(source.xCoord, source.yCoord, source.zCoord);
        if (vanilla != null) actual = vanilla.opening().returnedPosition();
        return Optional.of(new ContainerWindowEvent(id, expectedType, actual, now));
    }

    @Override
    public String verifiedType(String raw) {
        return terminal != null && TerminalWindow.type(raw) ? TerminalWindow.TYPE : raw;
    }

    @Override
    public boolean networkWindow() {
        return terminal != null;
    }

    @Override
    public boolean selectedCarrier(int index, ItemKey item) {
        return terminal != null && terminal.selectedCarrier(index, item);
    }

    @Override
    public boolean canFill(Map<String, String> params) {
        return terminal != null && silent
            && current(screen.inventorySlots.windowId)
            && terminal.canFill(screen, player.inventory.getItemStack(), params);
    }

    void fillCarrier(int id, TargetRef ref, Map<String, String> params) {
        if (!matches(id, ref) || !canFill(params)) throw new NotSent("终端或容器已改变");
        terminal.fill(screen, player.inventory.getItemStack(), params);
    }

    @Override
    public boolean awaitingInventory() {
        return terminal != null && !terminal.ready(screen);
    }

    @Override
    public boolean canTakeOne(ItemKey item) {
        return terminal != null && silent
            && current(screen.inventorySlots.windowId)
            && terminal.canTakeOne(screen, item, player.inventory.getItemStack());
    }

    void takeOne(int id, TargetRef ref, ItemKey item) {
        if (!matches(id, ref) || !canTakeOne(item)) throw new NotSent("未核实当前终端或选中物品");
        terminal.take(screen, item, player.inventory.getItemStack());
    }

    boolean machine() {
        return ordinarySlots || port != null && (port.kind() == StoragePort.Kind.OUTPUT || port.kind() == StoragePort.Kind.COVER
            || port.kind() == StoragePort.Kind.TANK_WINDOW);
    }

    @Override
    public Optional<WindowLayout> mappedLayout() {
        return Optional.ofNullable(layout);
    }

    @Override
    public boolean canPlaceFromPlayer(int source, int targetSlot) {
        if (!ordinarySlots || !silent || screen == null || !current(screen.inventorySlots.windowId)
            || !layout.inputs().containsValue(targetSlot)) return false;
        Integer mapped = layout.backpack().get(source);
        if (mapped == null) return false;
        Slot from = player.openContainer.getSlot(mapped);
        Slot to = player.openContainer.getSlot(targetSlot);
        ItemStack stack = from.getStack();
        return stack != null && from.canTakeStack(player) && to.getStack() == null
            && canPlace(to, null, stack.copy(), 0);
    }

    Map<Integer, Integer> backingSlots() {
        return backing;
    }

    @Override
    public boolean machineWindow() {
        return machine();
    }

    @Override
    public long internalCount(ItemKey item) {
        return port != null && port.kind() == StoragePort.Kind.OUTPUT
            ? MachineStorageWindow.internalCount(source, item, keys)
            : -1L;
    }

    static boolean validLayout(Container window, Object source, IInventory backpack, int count) {
        if (!(source instanceof IInventory) || source == backpack
            || backpack == null
            || window == null
            || window.inventorySlots.size() != count
            || count <= 36
            || count > 171) return false;
        int size = count - 36;
        if (((IInventory) source).getSizeInventory() != size) return false;
        for (int index = 0; index < count; index++) {
            Object raw = window.inventorySlots.get(index);
            if (!(raw instanceof Slot)) return false;
            Slot slot = (Slot) raw;
            if (slot.slotNumber != index || slot.inventory != (index < size ? source : backpack)
                || slot.getSlotIndex() != (index < size ? index : (index - size + 9) % 36)) return false;
        }
        return true;
    }

    private boolean current(int id) {
        Minecraft mc = client();
        if (restore || player == null
            || player != mc.thePlayer
            || screen == null
            || player.openContainer != screen.inventorySlots
            || player.openContainer.windowId != id
            || !ordinarySlots && !access.port(target)
                .filter(port::equals)
                .isPresent()
            || (source != null && loaded(mc, target.position()) != source)) return false;
        Container window = player.openContainer;
        if (ordinarySlots) {
            WindowLayout actual = ModularWindowLayout.inspect(window, target.position()).orElse(null);
            if (source == null || actual == null || (layout != null && (layout.count() != actual.count()
                || !layout.inputs().equals(actual.inputs()) || !layout.outputs().equals(actual.outputs())
                || !layout.backpack().equals(actual.backpack())))) return false;
            layout = actual;
            backing = actual.backing();
            return true;
        }
        if (terminal != null) return terminal.matches(player, screen, source, port) && completeBackpack(window);
        if (machine()) {
            Map<Integer, Integer> current = MachineStorageWindow.mapping(window, player.inventory, source, port);
            if (current.isEmpty() || (!backing.isEmpty() && !backing.equals(current)) || !completeBackpack(window))
                return false;
            backing = current;
            return true;
        }
        Object owner = source;
        if (port.kind() == StoragePort.Kind.CHEST) {
            if (vanilla == null || !vanilla.matches(mc, window, source, target)) return false;
            owner = ((ContainerChest) window).getLowerChestInventory();
        }
        return validLayout(window, owner, player.inventory, window.inventorySlots.size());
    }

    private boolean completeBackpack(Container window) {
        boolean[] seen = new boolean[36];
        int found = 0;
        for (int n = 0; n < window.inventorySlots.size(); n++) {
            Slot slot = window.getSlot(n);
            if (slot == null || slot.slotNumber != n) return false;
            if (!(machine() ? MachineStorageWindow.playerSlot(slot, player.inventory)
                : slot.inventory == player.inventory)) continue;
            int index = slot.getSlotIndex();
            if (index < 0 || index >= 36 || seen[index]) return false;
            seen[index] = true;
            found++;
        }
        return found == 36;
    }

    @Override
    public boolean matches(int id, TargetRef target) {
        return current(id) && player.dimension == target.dimensionId()
            .value() && target.equals(this.target);
    }

    @Override
    public boolean enterSilentMode(int id, TargetRef target) {
        Minecraft mc = client();
        if (silent || !matches(id, target) || mc.currentScreen != null || player.inventory.getItemStack() != null) {
            return false;
        }
        // Display was withheld at arrival. Only now can gated transactions use this container.
        silent = true;
        return true;
    }

    short click(int id, int index, int button, int mode) {
        if (!silent || !current(id)
            || client().currentScreen != null
            || index < 0
            || index >= player.openContainer.inventorySlots.size()
            || button < 0
            || button > 1
            || (mode != 0 && !(mode == 1 && button == 0))) throw new IllegalStateException("窗口点击条件已变化");
        // Same single transaction as PlayerControllerMP.windowClick. Capture the exact id before
        // dispatch rather than predicting a transaction counter or accepting an unrelated C0E.
        Container window = player.openContainer;
        Slot slot = window.getSlot(index);
        ItemStack carried = player.inventory.getItemStack();
        ItemStack existing = slot.getStack();
        if (carried == null) {
            if (existing == null || !slot.canTakeStack(player) || existing.stackSize > existing.getMaxStackSize()) {
                throw new WindowTransport.NotSent("来源物品已变化或槽位不允许取出");
            }
            if (mode == 0 && !machine()
                && (!slot.isItemValid(existing) || existing.stackSize > slot.getSlotStackLimit())) {
                throw new WindowTransport.NotSent("原槽不允许安全拆堆");
            }
        } else if (!canPlace(slot, existing, carried, button)) {
            throw new WindowTransport.NotSent("实际槽位不允许本次取出或原槽放回");
        }
        short action = window.getNextTransactionID(player.inventory);
        ItemStack predicted = window.slotClick(index, button, mode, player);
        if (!current(id)) throw new IllegalStateException("点击时窗口已替换");
        sending = true;
        try {
            player.sendQueue.addToSendQueue(new C0EPacketClickWindow(id, index, button, mode, predicted, action));
        } finally {
            sending = false;
        }
        return action;
    }

    private static boolean canPlace(Slot slot, ItemStack existing, ItemStack carried, int button) {
        if (!slot.isItemValid(carried)) return false;
        if (existing != null
            && (!existing.isItemEqual(carried) || !ItemStack.areItemStackTagsEqual(existing, carried))) {
            return false;
        }
        long total = (existing == null ? 0L : existing.stackSize) + (button == 1 ? 1L : carried.stackSize);
        return total <= Math.min(carried.getMaxStackSize(), slot.getSlotStackLimit());
    }

    void close(int id) {
        if (!silent || !current(id) || player.inventory.getItemStack() != null || client().currentScreen != null) {
            throw new IllegalStateException("窗口或临时持物已变化");
        }
        GuiContainer closing = screen;
        EntityClientPlayerMP current = player;
        clear();
        current.closeScreen();
        closing.onGuiClosed();
    }

    @Override
    public void release() {
        if (screen != null) restore = true;
        else clear();
    }

    @Override
    public void tick() {
        if (!restore) return;
        Minecraft mc = client();
        if (player != mc.thePlayer || player.openContainer != screen.inventorySlots || player.worldObj != mc.theWorld
            || initialId > 0 && player.openContainer.windowId != initialId) {
            clear();
        } else if (mc.currentScreen == null) {
            GuiContainer previous = screen;
            clear();
            mc.displayGuiScreen(previous);
        }
    }

    @Override
    public void discardSession() {
        clear();
    }

    private void clear() {
        target = null;
        vanilla = null;
        port = null;
        ordinarySlots = false;
        layout = null;
        expectedType = null;
        initialId = 0;
        terminal = null;
        wanted = null;
        units = 0;
        backing = Collections.emptyMap();
        screen = null;
        source = null;
        player = null;
        silent = false;
        restore = false;
        displayed = false;
    }
}
