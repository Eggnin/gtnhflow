package com.gtnhflow.platform.motor.adapter;

import java.util.Map;
import java.util.Optional;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.client.C0EPacketClickWindow;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.Vec3;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.container.WindowTransport;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.eventhandler.Event;

/**
 * Client-thread IronChest 6.1.13 transport. Uses the container actually created by Forge,
 * never an inventory reconstructed from a display. Adapted from GTNHRTS HeadlessContainerHelper
 * and ContainerSlotAdapter (LGPL-3.0, see docs/storage.md).
 */
final class IronChestTransport implements WindowTransport {

    private static final String TYPE = "cpw.mods.ironchest.ContainerIronChest";
    private static final String GUI = "cpw.mods.ironchest.client.GUIChest";
    private final Thread thread = Thread.currentThread();
    private TileEntity source;
    private EntityClientPlayerMP player;
    private GuiContainer screen;
    private boolean displayed;
    private boolean silent;
    private boolean sending;
    private boolean restore;

    private Minecraft client() {
        if (thread != Thread.currentThread()) throw new IllegalStateException("容器只能在客户端主线程操作");
        return Minecraft.getMinecraft();
    }

    private static TileEntity loaded(Minecraft mc, BlockPos3 pos) {
        if (mc == null || mc.theWorld == null || mc.thePlayer == null || mc.thePlayer.worldObj != mc.theWorld) return null;
        Chunk chunk = mc.theWorld.getChunkProvider().provideChunk(pos.x() >> 4, pos.z() >> 4);
        if (chunk == null || !chunk.isChunkLoaded || chunk.isEmpty()
            || chunk.xPosition != pos.x() >> 4 || chunk.zPosition != pos.z() >> 4) return null;
        TileEntity tile = mc.theWorld.getTileEntity(pos.x(), pos.y(), pos.z());
        return tile != null && !tile.isInvalid() && tile.getWorldObj() == mc.theWorld ? tile : null;
    }

    @Override
    public boolean supports(ActionKind kind, TargetRef target, Map<String, String> params) {
        if (!"container.local_chest".equals(target.resourceKey().namespace()) || target.endpointId().isPresent()) {
            return false;
        }
        Minecraft mc = client();
        TileEntity tile = loaded(mc, target.position());
        if (!(tile instanceof IInventory) || mc.thePlayer.dimension != target.dimensionId().value()
            || !tile.getClass().getName().startsWith("cpw.mods.ironchest.TileEntity")) return false;
        if (kind == ActionKind.OPEN_CONTAINER) {
            ModContainer mod = Loader.instance().getIndexedModList().get("IronChest");
            return mod != null && "6.1.13".equals(mod.getVersion())
                && TYPE.equals(params.get(MotorParameterKeys.EXPECTED_CONTAINER_TYPE))
                && !mc.theWorld.isSideSolid(tile.xCoord, tile.yCoord + 1, tile.zCoord, ForgeDirection.DOWN)
                && source == null && mc.currentScreen == null && mc.inGameHasFocus
                && mc.thePlayer.openContainer == mc.thePlayer.inventoryContainer
                && mc.thePlayer.getHeldItem() == null && !mc.thePlayer.isSneaking();
        }
        return silent && !restore && screen != null && matches(screen.inventorySlots.windowId, target);
    }

    void open(BlockPos3 pos, BlockFace face) {
        Minecraft mc = client();
        EntityClientPlayerMP current = mc.thePlayer;
        TileEntity tile = loaded(mc, pos);
        if (source != null || tile == null || current.getHeldItem() != null || current.isSneaking()
            || current.openContainer != current.inventoryContainer || mc.currentScreen != null) {
            throw new WindowTransport.NotSent("开箱条件已变化");
        }
        int side = face.ordinal();
        Vec3 inside = Vec3.createVectorHelper(pos.x() + 0.5 + face.dx() * 0.25,
            pos.y() + 0.5 + face.dy() * 0.25, pos.z() + 0.5 + face.dz() * 0.25);
        MovingObjectPosition ray = mc.theWorld.rayTraceBlocks(current.getPosition(1.0F), inside, false);
        if (ray == null || ray.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK || ray.hitVec == null
            || ray.sideHit != side || ray.blockX != pos.x() || ray.blockY != pos.y() || ray.blockZ != pos.z()
            || ray.hitVec.distanceTo(current.getPosition(1.0F)) > mc.playerController.getBlockReachDistance()) {
            throw new WindowTransport.NotSent("开箱前视线或触距变化");
        }
        PlayerInteractEvent event = ForgeEventFactory.onPlayerInteract(current,
            PlayerInteractEvent.Action.RIGHT_CLICK_BLOCK, pos.x(), pos.y(), pos.z(), side, mc.theWorld);
        if (event.isCanceled() || event.useBlock == Event.Result.DENY || loaded(mc, pos) != tile
            || mc.thePlayer != current || current.getHeldItem() != null || current.inventory.getItemStack() != null
            || current.openContainer != current.inventoryContainer || mc.currentScreen != null) {
            throw new WindowTransport.NotSent("交互被取消或目标已变化");
        }
        source = tile;
        player = current;
        sending = true;
        try {
            mc.playerController.onPlayerRightClick(current, mc.theWorld, null, pos.x(), pos.y(), pos.z(), side, ray.hitVec);
        } finally {
            sending = false;
        }
    }

    @Override
    public boolean sending() {
        return sending;
    }

    @Override
    public boolean observeDisplay(ContainerWindowEvent event) {
        if (source == null || displayed || event.windowId() != 0 || !TYPE.equals(event.containerTypeName())
            || event.targetPosition().isPresent()) return false;
        displayed = true;
        return true;
    }

    @Override
    public Optional<ContainerWindowEvent> identify(int id, int count, long now) {
        Minecraft mc = client();
        if (!displayed || restore || player == null || player != mc.thePlayer || id <= 0 || id > 100
            || player.openContainer == null || player.openContainer.windowId != id
            || !TYPE.equals(player.openContainer.getClass().getName())
            || !validLayout(player.openContainer, source, player.inventory, count)) return Optional.empty();
        if (screen == null) {
            if (!(mc.currentScreen instanceof GuiContainer) || !GUI.equals(mc.currentScreen.getClass().getName())
                || ((GuiContainer) mc.currentScreen).inventorySlots != player.openContainer) return Optional.empty();
            screen = (GuiContainer) mc.currentScreen;
        }
        BlockPos3 actual = new BlockPos3(source.xCoord, source.yCoord, source.zCoord);
        if (screen.inventorySlots != player.openContainer || loaded(mc, actual) != source) return Optional.empty();
        return Optional.of(new ContainerWindowEvent(id, TYPE, actual, now));
    }

    static boolean validLayout(Container window, Object source, IInventory backpack, int count) {
        if (!(source instanceof IInventory) || source == backpack || backpack == null || window == null
            || window.inventorySlots.size() != count || count <= 36 || count > 171) return false;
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
        return !restore && player != null && player == mc.thePlayer && source != null && screen != null
            && player.openContainer == screen.inventorySlots && player.openContainer.windowId == id
            && loaded(mc, new BlockPos3(source.xCoord, source.yCoord, source.zCoord)) == source
            && validLayout(player.openContainer, source, player.inventory, player.openContainer.inventorySlots.size());
    }

    @Override
    public boolean matches(int id, TargetRef target) {
        return current(id) && player.dimension == target.dimensionId().value()
            && target.position().equals(new BlockPos3(source.xCoord, source.yCoord, source.zCoord));
    }

    @Override
    public boolean enterSilentMode(int id, TargetRef target) {
        Minecraft mc = client();
        if (silent || !matches(id, target) || mc.currentScreen != screen || player.inventory.getItemStack() != null) {
            return false;
        }
        // Do not call onGuiClosed on an active container. Keep the exact GUI for safe handback.
        silent = true;
        mc.currentScreen = null;
        mc.setIngameFocus();
        return mc.currentScreen == null && current(id);
    }

    short click(int id, int index, int button, int mode) {
        if (!silent || !current(id) || client().currentScreen != null || index < 0
            || index >= player.openContainer.inventorySlots.size() || button < 0 || button > 1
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
            if (mode == 0 && (!slot.isItemValid(existing) || existing.stackSize > slot.getSlotStackLimit())) {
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
        if (existing != null && (!existing.isItemEqual(carried) || !ItemStack.areItemStackTagsEqual(existing, carried))) {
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
        if (silent) restore = true;
        else clear();
    }

    @Override
    public void tick() {
        if (!restore) return;
        Minecraft mc = client();
        if (player != mc.thePlayer || player.openContainer != screen.inventorySlots || player.worldObj != mc.theWorld) {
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
        screen = null;
        source = null;
        player = null;
        silent = false;
        restore = false;
        displayed = false;
    }
}
