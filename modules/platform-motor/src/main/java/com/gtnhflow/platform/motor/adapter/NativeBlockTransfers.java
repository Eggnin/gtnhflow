package com.gtnhflow.platform.motor.adapter;

import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.client.C0BPacketEntityAction;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fluids.FluidContainerRegistry;
import net.minecraftforge.fluids.IFluidContainerItem;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.MotorPlayerController.DirectStorageSnapshot;
import com.gtnhflow.platform.motor.MotorPlayerController.Vec3d;
import com.gtnhflow.platform.motor.container.AtomicExecutionCoordinator;
import com.gtnhflow.platform.motor.container.BlockTransferTransport;
import com.gtnhflow.platform.motor.container.WindowTransport;
import com.jaquadro.minecraft.storagedrawers.StorageDrawers;
import com.jaquadro.minecraft.storagedrawers.block.BlockDrawers;
import com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityDrawers;
import com.jaquadro.minecraft.storagedrawers.network.BlockClickMessage;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.eventhandler.Event;
import mcp.mobius.betterbarrels.BetterBarrels;

/** One normal player interaction. Reading a live tile is never sufficient to confirm delivery. */
final class NativeBlockTransfers implements BlockTransferTransport {

    private final Function<ItemStack, Optional<ItemKey>> keys;
    private Function<BlockPos3, Optional<ContainerInventorySnapshot>> sample;
    private Function<TargetRef, Optional<StoragePort>> resolve;
    private Function<FluidKey, Optional<CarrierFill>> carrier;
    private TileEntity sentTo;
    private EntityClientPlayerMP sender;

    NativeBlockTransfers(Function<ItemStack, Optional<ItemKey>> keys) {
        this.keys = keys;
    }

    @Override
    public void bind(Function<BlockPos3, Optional<ContainerInventorySnapshot>> sample,
        Function<TargetRef, Optional<StoragePort>> resolve, Function<FluidKey, Optional<CarrierFill>> carrier) {
        this.sample = sample;
        this.resolve = resolve;
        this.carrier = carrier;
    }

    @Override
    public boolean supports(String adapter) {
        if (sample == null) return false;
        switch (adapter) {
            case DirectBlockStorageAdapter.ADAPTER_STORAGE_DRAWERS:
                return Loader.isModLoaded("StorageDrawers");
            case DirectBlockStorageAdapter.ADAPTER_AIMED_DRAWER:
                return Loader.isModLoaded("functionalstorage");
            case DirectBlockStorageAdapter.ADAPTER_JABBA_BARREL:
                return Loader.isModLoaded("JABBA");
            case DirectBlockStorageAdapter.ADAPTER_TANK:
                return true;
            default:
                return false;
        }
    }

    Optional<StoragePort> port(TargetRef target) {
        return resolve == null ? Optional.empty() : resolve.apply(target);
    }

    boolean matchesCarrier(Map<String, String> params) {
        CarrierFill selected = FluidTransferVerifier.parse(params);
        return selected != null && carrier != null
            && FluidTransferVerifier.matches(
                selected,
                carrier.apply(selected.fluid())
                    .orElse(null));
    }

    Optional<DirectStorageSnapshot> read(BlockPos3 pos) {
        if (sample == null) return Optional.empty();
        return sample.apply(pos)
            .map(s -> {
                java.util.List<SlotSnapshot> slots = new java.util.ArrayList<>();
                for (SlotSnapshot row : s.itemSlots()) slots.add(
                    row.presence() == com.gtnhflow.api.publicapi.model.SlotPresence.ZERO_QUANTITY
                        ? SlotSnapshot.empty(row.slotIndex())
                        : row);
                return new DirectStorageSnapshot(slots, s.fluidSlots());
            });
    }

    @Override
    public Optional<Vec3d> aim(TargetRef ref, Map<String, String> params) {
        StoragePort port = resolve.apply(ref)
            .orElse(null);
        if (port == null || port.kind() != StoragePort.Kind.AIMED_DRAWER) return Optional.empty();
        Minecraft mc = Minecraft.getMinecraft();
        ContainerInventorySnapshot current = sample.apply(ref.position())
            .orElse(null);
        if (current == null || !current.targetRef()
            .equals(ref)) return Optional.empty();
        MovingObjectPosition hit = DrawerAim.find(
            mc,
            current,
            port.face()
                .get(),
            params,
            false);
        return hit == null ? Optional.empty()
            : Optional.of(new Vec3d(hit.hitVec.xCoord, hit.hitVec.yCoord, hit.hitVec.zCoord));
    }

    @Override
    public boolean stillCurrent(TargetRef target) {
        Minecraft mc = Minecraft.getMinecraft();
        return sender != null && sender == mc.thePlayer
            && sentTo != null
            && sender.openContainer == sender.inventoryContainer
            && StorageWindowTransport.loaded(mc, target.position()) == sentTo
            && resolve.apply(target)
                .isPresent();
    }

    @Override
    public void reset() {
        sender = null;
        sentTo = null;
    }

    @Override
    public String refusal(TargetRef target, Map<String, String> params) {
        Minecraft mc = Minecraft.getMinecraft();
        EntityClientPlayerMP player = mc.thePlayer;
        StoragePort port = resolve.apply(target)
            .orElse(null);
        if (port == null || player == null
            || player.capabilities.isCreativeMode
            || player.openContainer != player.inventoryContainer
            || mc.currentScreen != null
            || !mc.inGameHasFocus
            || player.inventory.getItemStack() != null
            || !MotorParameterKeys.DIR_DIRECT_EXTRACT.equals(params.get(MotorParameterKeys.OPERATION_DIRECTION))) {
            return "需要正常游戏状态、已核实的来源和空临时持物位";
        }
        String adapter = params.get(MotorParameterKeys.ADAPTER_ID);
        ContainerInventorySnapshot state = sample.apply(target.position())
            .filter(
                s -> s.targetRef()
                    .equals(target))
            .orElse(null);
        if (state == null) return "无法核实当前设备库存";
        if ((port.kind() == StoragePort.Kind.TANK || port.kind() == StoragePort.Kind.FLUID_DRAWER)
            && DirectBlockStorageAdapter.ADAPTER_TANK.equals(adapter)) {
            CarrierFill fill = FluidTransferVerifier.parse(params);
            if (fill == null || !FluidTransferVerifier.matches(
                fill,
                carrier.apply(fill.fluid())
                    .orElse(null))
                || state.fluidSlots()
                    .stream()
                    .noneMatch(
                        f -> fill.fluid()
                            .equals(
                                f.fluidKey()
                                    .orElse(null))
                            && f.amountMb() >= fill.amountMb()))
                return "手持空容器或可用流体已变化";
            if (port.kind() == StoragePort.Kind.FLUID_DRAWER && fill.count() != 1) return "流体抽屉每次请手持一个空容器";
            if (fill.count() > 1 && player.inventory.getFirstEmptyStack() < 0) return "需要空背包格接收满容器";
            return checkColumn(mc, target.position());
        }
        if (!"1".equals(params.get(MotorParameterKeys.EXPECTED_DELTA_UNITS))) return "直接提取只允许逐件执行";
        ItemKey item = AtomicExecutionCoordinator.parseItemKey(params);
        if (item == null || state.itemSlots()
            .stream()
            .noneMatch(
                s -> item.equals(
                    s.itemKey()
                        .orElse(null))
                    && s.count() > 0)) {
            return "未找到目标物品";
        }
        // Repeat the check after the Forge event as well. Vanilla can ignore damage for items without subtypes.
        int protectedCount = "true".equals(params.get("restrictMerges")) ? 36 : 9;
        for (int i = 0; i < protectedCount; i++) {
            ItemStack stack = player.inventory.getStackInSlot(i);
            if (stack == null || !stack.isStackable() || stack.stackSize >= Math.min(64, stack.getMaxStackSize())) continue;
            ItemKey other = keys.apply(stack).orElse(null);
            if (other == null) return "无法核实已有物品";
            if (other.registryName().equals(item.registryName()) && other.equivalenceNbt().equals(item.equivalenceNbt())
                && (!stack.getHasSubtypes() || other.meta() == item.meta())
                && (!item.equals(other) || !Integer.toString(stack.stackSize).equals(params.get("mergeBefore." + i)))) {
                return "取物可能合入未授权的第 " + (i + 1) + " 格";
            }
        }
        // addItemStackToInventory can put the first delivered item in the selected hotbar slot.
        ItemStack hand = player.getHeldItem();
        if (hand != null && (!"true".equals(params.get("continuedExtraction")) || !keys.apply(hand)
            .filter(item::equals)
            .isPresent())) return "取物前请空手";
        if (player.inventory.getFirstEmptyStack() < 0
            && (hand == null || !hand.isStackable() || hand.stackSize >= Math.min(64, hand.getMaxStackSize()))) {
            return "背包没有可用空间";
        }
        if (mc.gameSettings.keyBindAttack.getIsKeyPressed()) return "请先结束正在进行的方块交互";
        if (port.kind() == StoragePort.Kind.DRAWER && DirectBlockStorageAdapter.ADAPTER_STORAGE_DRAWERS.equals(adapter)
            && port.face()
                .get()
                .name()
                .equals(params.get(MotorParameterKeys.INTERACT_FACE)))
            return null;
        if (port.kind() == StoragePort.Kind.AIMED_DRAWER
            && DirectBlockStorageAdapter.ADAPTER_AIMED_DRAWER.equals(adapter)
            && port.face()
                .get()
                .name()
                .equals(params.get(MotorParameterKeys.INTERACT_FACE))) {
            return !player.isSneaking() && DrawerAim.find(
                mc,
                state,
                port.face()
                    .get(),
                params,
                true) != null ? null : "玩家朝向已离开目标格或正在交互";
        }
        if (port.kind() == StoragePort.Kind.BARREL && DirectBlockStorageAdapter.ADAPTER_JABBA_BARREL.equals(adapter)) {
            if (!mc.isSingleplayer() && state.itemSlots()
                .get(0)
                .count() > 1) return "远端木桶点击反转配置无法核实";
            return null;
        }
        return "设备类型与取物方式不符";
    }

    private static String checkColumn(Minecraft mc, BlockPos3 pos) {
        TileEntity tile = StorageWindowTransport.loaded(mc, pos);
        if (tile == null) return "储罐已卸载";
        String type = tile.getClass()
            .getName();
        if (type.equals("buildcraft.factory.TileTank") || type.equals("com.indemnity83.irontank.tile.TileIronTank")) {
            for (BlockFace face : new BlockFace[] { BlockFace.DOWN, BlockFace.UP }) {
                TileEntity adjacent = StorageWindowTransport.loaded(mc, pos.offset(face));
                if (adjacent != null && type.equals(
                    adjacent.getClass()
                        .getName()))
                    return "多节储罐无法将扣量归属到单个授权目标";
            }
        }
        return null;
    }

    void send(String adapter, BlockPos3 pos, BlockFace face, Map<String, String> params) {
        Minecraft mc = Minecraft.getMinecraft();
        TileEntity tile = StorageWindowTransport.loaded(mc, pos);
        ContainerInventorySnapshot state = sample.apply(pos)
            .orElseThrow(() -> new WindowTransport.NotSent("来源已失效"));
        String reason = refusal(state.targetRef(), params);
        if (tile == null || reason != null) throw new WindowTransport.NotSent(reason);
        EntityClientPlayerMP player = mc.thePlayer;
        boolean liquid = DirectBlockStorageAdapter.ADAPTER_TANK.equals(adapter);
        PlayerInteractEvent event = ForgeEventFactory.onPlayerInteract(
            player,
            liquid ? PlayerInteractEvent.Action.RIGHT_CLICK_BLOCK : PlayerInteractEvent.Action.LEFT_CLICK_BLOCK,
            pos.x(),
            pos.y(),
            pos.z(),
            face.ordinal(),
            mc.theWorld);
        if (event.isCanceled() || event.useBlock == Event.Result.DENY
            || liquid && event.useItem == Event.Result.DENY
            || StorageWindowTransport.loaded(mc, pos) != tile
            || refusal(state.targetRef(), params) != null) {
            throw new WindowTransport.NotSent("交互被拒绝或目标已变化");
        }
        sender = player;
        sentTo = tile;
        if (DirectBlockStorageAdapter.ADAPTER_STORAGE_DRAWERS.equals(adapter)) {
            Drawer.send(mc, pos, face, tile, state, AtomicExecutionCoordinator.parseItemKey(params));
            return;
        }
        boolean functional = tile.getClass()
            .getName()
            .startsWith("com.hfstudio.functionalstorage.");
        MovingObjectPosition ray = functional ? DrawerAim.find(mc, state, face, params, !liquid)
            : ray(mc, pos, face, 0.5F + face.dx() * 0.25F, 0.5F + face.dy() * 0.25F, 0.5F + face.dz() * 0.25F);
        if (ray == null) throw new WindowTransport.NotSent("目标面被遮挡或超出触距");
        if (liquid) {
            // No local tank drain or inventory prediction. The normal server activation owns both changes.
            ItemStack hand = player.getHeldItem();
            mc.playerController.updateController();
            boolean sneak = !functional && hand.getItem() instanceof IFluidContainerItem
                && !FluidContainerRegistry.isContainer(hand)
                && "IC2:itemFluidCell".equals(params.get(MotorParameterKeys.EMPTY_REGISTRY));
            boolean previous = player.isSneaking();
            if (sneak != previous) player.sendQueue.addToSendQueue(new C0BPacketEntityAction(player, sneak ? 1 : 2));
            try {
                player.sendQueue.addToSendQueue(
                    new C08PacketPlayerBlockPlacement(
                        pos.x(),
                        pos.y(),
                        pos.z(),
                        face.ordinal(),
                        hand,
                        (float) (ray.hitVec.xCoord - pos.x()),
                        (float) (ray.hitVec.yCoord - pos.y()),
                        (float) (ray.hitVec.zCoord - pos.z())));
            } finally {
                if (sneak != previous)
                    player.sendQueue.addToSendQueue(new C0BPacketEntityAction(player, previous ? 1 : 2));
            }
        } else {
            tap(mc, pos, face, functional ? false : Barrel.single());
        }
    }

    static MovingObjectPosition ray(Minecraft mc, BlockPos3 p, BlockFace face, float x, float y, float z) {
        Vec3 end = Vec3.createVectorHelper(p.x() + x, p.y() + y, p.z() + z);
        MovingObjectPosition hit = mc.theWorld.rayTraceBlocks(mc.thePlayer.getPosition(1F), end, false);
        if (hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK
            || hit.hitVec == null
            || hit.blockX != p.x()
            || hit.blockY != p.y()
            || hit.blockZ != p.z()
            || hit.sideHit != face.ordinal()
            || hit.hitVec.distanceTo(mc.thePlayer.getPosition(1F)) > mc.playerController.getBlockReachDistance())
            return null;
        return hit;
    }

    /** GTNHRTS StorageDrawerBridge: try the real rotation and confirm the actual ray maps to the selected drawer. */
    private static final class Drawer {

        static void send(Minecraft mc, BlockPos3 p, BlockFace face, TileEntity tile, ContainerInventorySnapshot state,
            ItemKey key) {
            TileEntityDrawers drawers = (TileEntityDrawers) tile;
            BlockDrawers block = (BlockDrawers) drawers.getBlockType();
            int direction = face.ordinal();
            if (direction != drawers.getDirection()) throw new WindowTransport.NotSent("抽屉朝向已变化");
            for (SlotSnapshot slot : state.itemSlots()) {
                if (slot.count() <= 0 || !key.equals(
                    slot.itemKey()
                        .orElse(null)))
                    continue;
                for (float u : new float[] { 0.25F, 0.75F, 0.5F }) for (float v : new float[] { 0.25F, 0.75F, 0.5F }) {
                    float[] uv = DirectBlockStorageAdapter.drawerFaceHitPoint(direction, u, v, block.halfDepth);
                    MovingObjectPosition hit = ray(
                        mc,
                        p,
                        face,
                        uv[0] - face.dx() * 0.01F,
                        uv[1] - face.dy() * 0.01F,
                        uv[2] - face.dz() * 0.01F);
                    if (hit == null) continue;
                    float x = (float) (hit.hitVec.xCoord - p.x()), y = (float) (hit.hitVec.yCoord - p.y()),
                        z = (float) (hit.hitVec.zCoord - p.z());
                    if (block.getDrawerSlot(direction, drawers.getRotation(), x, y, z) != slot.slotIndex()) continue;
                    StorageDrawers.network.sendToServer(
                        new BlockClickMessage(
                            p.x(),
                            p.y(),
                            p.z(),
                            direction,
                            x,
                            y,
                            z,
                            mc.thePlayer.isSneaking(),
                            false));
                    return;
                }
            }
            throw new WindowTransport.NotSent("未找到可见且对应目标槽的抽屉正面");
        }
    }

    /** GTNHRTS StorageFetchAction.tickBarrel: a single tap, never a sustained break. */
    private static final class Barrel {

        static boolean single() {
            return !BetterBarrels.reverseBehaviourClickLeft;
        }
    }

    private static void tap(Minecraft mc, BlockPos3 p, BlockFace face, boolean sneak) {
        EntityClientPlayerMP player = mc.thePlayer;
        float hardness = mc.theWorld.getBlock(p.x(), p.y(), p.z())
            .getPlayerRelativeBlockHardness(player, mc.theWorld, p.x(), p.y(), p.z());
        if (!Float.isFinite(hardness) || hardness >= 1F
            || hardness < 0
            || player.getHeldItem() != null && !player.getHeldItem()
                .isStackable()) {
            throw new WindowTransport.NotSent("当前手持物或方块硬度不适合单击取物");
        }
        boolean before = player.isSneaking();
        if (before != sneak) player.sendQueue.addToSendQueue(new C0BPacketEntityAction(player, sneak ? 1 : 2));
        try {
            mc.playerController.clickBlock(p.x(), p.y(), p.z(), face.ordinal());
            mc.playerController.resetBlockRemoving();
        } finally {
            if (before != sneak) player.sendQueue.addToSendQueue(new C0BPacketEntityAction(player, before ? 1 : 2));
        }
    }
}
