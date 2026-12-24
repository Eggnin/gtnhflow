package com.gtnhflow.platform.motor.adapter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import com.gtnhflow.api.internal.hook.WindowPresentation;
import com.gtnhflow.api.publicapi.diagnostics.PlayerFieldState;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.motor.MotorPlayerController;
import com.gtnhflow.platform.motor.MotorWorldTopology;
import com.gtnhflow.platform.motor.container.WindowLayout;
import com.gtnhflow.platform.motor.container.WindowTransport;
import com.gtnhflow.platform.motor.container.BlockTransferTransport;
import com.gtnhflow.platform.motor.nav.Rotation;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MovementInput;
import net.minecraft.util.Vec3;

/**
 * Live Minecraft 1.7.10 implementation of {@link MotorPlayerController}
 * (specs/platform-motor.md §1–§3).
 *
 * <p>Movement inputs are layered over the player's controls. Only a separately installed,
 * target-specific transport may handle windows. Other protocols remain disabled.
 */
public final class Mc1710MotorPlayerController implements MotorPlayerController {

    private static final int MAIN_INVENTORY_SIZE = 36;
    private final Thread clientThread = Thread.currentThread();
    private final VisibleWindowSource visibleWindows = new VisibleWindowSource();

    @Override
    public Optional<WindowLayout.Source> visibleWindows() {
        return Optional.of(visibleWindows);
    }

    private final Map<SimulatedInput, Boolean> simulatedInputs =
        new EnumMap<SimulatedInput, Boolean>(SimulatedInput.class);

    private final Function<ItemStack, Optional<ItemKey>> itemIdentity;
    private final StorageWindowTransport windows;
    private final NativeBlockTransfers blocks;

    public Mc1710MotorPlayerController(Function<ItemStack, Optional<ItemKey>> itemIdentity) {
        this(itemIdentity, false);
    }

    public Mc1710MotorPlayerController(Function<ItemStack, Optional<ItemKey>> itemIdentity, boolean localWindows) {
        this(itemIdentity, localWindows, false);
    }

    public Mc1710MotorPlayerController(Function<ItemStack, Optional<ItemKey>> itemIdentity, boolean localWindows,
        boolean mappedWindows) {
        this.itemIdentity = Objects.requireNonNull(itemIdentity, "itemIdentity");
        blocks = localWindows ? new NativeBlockTransfers(itemIdentity) : null;
        windows = localWindows || mappedWindows ? new StorageWindowTransport(blocks, itemIdentity, mappedWindows) : null;
    }

    @Override public Optional<BlockTransferTransport> blockTransfers() { return Optional.ofNullable(blocks); }

    public WindowPresentation<GuiContainer> windowPresentation() {
        return windows;
    }

    @Override public boolean supportsProtocolAdapter(String id) {
        return blocks != null && (blocks.supports(id)
            || Ae2TerminalProtocolAdapter.ADAPTER_ID.equals(id) && StorageWindowTransport.terminalEnabled());
    }

    @Override
    public Optional<WindowTransport> windowTransport() {
        return Optional.ofNullable(windows);
    }

    private static Minecraft mc() {
        return Minecraft.getMinecraft();
    }

    @Override
    public boolean isWorldLoaded() {
        Minecraft m = mc();
        return m != null && m.theWorld != null && m.thePlayer != null;
    }

    @Override
    public BlockPos3 playerFeet() {
        EntityPlayerSP p = mc().thePlayer;
        if (p == null) {
            return new BlockPos3(0, 0, 0);
        }
        double feetY = p.boundingBox != null ? p.boundingBox.minY : (p.posY - p.yOffset);
        int blockY = p.onGround ? (int) Math.floor(feetY + 0.52D) : (int) Math.floor(feetY);
        return new BlockPos3((int) Math.floor(p.posX), blockY, (int) Math.floor(p.posZ));
    }

    @Override
    public Vec3d playerExactPosition() {
        EntityPlayerSP p = mc().thePlayer;
        if (p == null) {
            return new Vec3d(0.0D, 0.0D, 0.0D);
        }
        double feetY = p.boundingBox != null ? p.boundingBox.minY : (p.posY - p.yOffset);
        return new Vec3d(p.posX, feetY, p.posZ);
    }

    @Override
    public Vec3d playerEyePosition() {
        EntityPlayerSP p = mc().thePlayer;
        if (p == null) {
            return new Vec3d(0.0D, 1.62D, 0.0D);
        }
        Vec3 eye = p.getPosition(1.0F);
        return new Vec3d(eye.xCoord, eye.yCoord, eye.zCoord);
    }

    @Override
    public Rotation playerRotation() {
        EntityPlayerSP p = mc().thePlayer;
        if (p == null) {
            return new Rotation(0.0F, 0.0F);
        }
        return new Rotation(p.rotationYaw, p.rotationPitch);
    }

    @Override
    public boolean isOnGround() {
        EntityPlayerSP p = mc().thePlayer;
        return p != null && p.onGround;
    }

    @Override
    public boolean isInWater() {
        EntityPlayerSP p = mc().thePlayer;
        return p != null && p.isInWater();
    }

    @Override
    public boolean isOnLadder() {
        EntityPlayerSP p = mc().thePlayer;
        return p != null && p.isOnLadder();
    }

    @Override
    public boolean isNativeFlying() {
        EntityPlayerSP p = mc().thePlayer;
        return p != null && p.capabilities != null && p.capabilities.isFlying;
    }

    @Override
    public boolean isJetpackEnabled() {
        return false;
    }

    @Override
    public boolean isHoverEnabled() {
        return false;
    }

    @Override
    public double motionX() {
        EntityPlayerSP p = mc().thePlayer;
        return p != null ? p.motionX : 0.0D;
    }

    @Override
    public double motionY() {
        EntityPlayerSP p = mc().thePlayer;
        return p != null ? p.motionY : 0.0D;
    }

    @Override
    public double motionZ() {
        EntityPlayerSP p = mc().thePlayer;
        return p != null ? p.motionZ : 0.0D;
    }

    @Override
    public double blockReachDistance() {
        Minecraft m = mc();
        if (m != null && m.playerController != null) {
            return m.playerController.getBlockReachDistance();
        }
        return 0.0D;
    }

    @Override
    public boolean hasManualPlayerInput() {
        Minecraft m = mc();
        if (m == null || m.gameSettings == null) {
            return false;
        }
        return m.gameSettings.keyBindForward.getIsKeyPressed()
            || m.gameSettings.keyBindBack.getIsKeyPressed()
            || m.gameSettings.keyBindLeft.getIsKeyPressed()
            || m.gameSettings.keyBindRight.getIsKeyPressed()
            || m.gameSettings.keyBindJump.getIsKeyPressed()
            || m.gameSettings.keyBindSneak.getIsKeyPressed()
            || m.gameSettings.keyBindSprint.getIsKeyPressed()
            || m.gameSettings.keyBindAttack.getIsKeyPressed()
            || m.gameSettings.keyBindUseItem.getIsKeyPressed()
            || !m.inGameHasFocus || m.currentScreen != null;
    }

    @Override
    public MotorWorldTopology captureTopologySnapshot(BlockPos3 targetHint, int chunkRadius) {
        Minecraft m = mc();
        return Mc1710WorldTopologyAdapter.capture(
            m != null ? m.theWorld : null,
            m != null ? m.thePlayer : null,
            targetHint,
            chunkRadius);
    }

    @Override
    public void setSimulatedInput(SimulatedInput input, boolean active) {
        if (active) {
            simulatedInputs.put(input, Boolean.TRUE);
        } else {
            simulatedInputs.remove(input);
        }
        if (active) {
            attachMovementWrapperIfNeeded();
        }
    }

    @Override
    public void applySmoothLook(Rotation targetRotation, float maxTurnDegreesPerTick) {
        EntityPlayerSP p = mc().thePlayer;
        if (p == null || targetRotation == null) {
            return;
        }
        Rotation current = new Rotation(p.rotationYaw, p.rotationPitch);
        Rotation stepped = Rotation.stepTowards(current, targetRotation, maxTurnDegreesPerTick);
        p.rotationYaw = Rotation.unwrapYawRelativeTo(p.prevRotationYaw, stepped.yaw());
        p.rotationPitch = stepped.pitch();
    }

    @Override
    public void releaseAllSimulatedInputs(String reason) {
        simulatedInputs.clear();
        Minecraft m = mc();
        if (m != null && m.thePlayer != null && m.thePlayer.movementInput instanceof MotorMovementInput
            && ((MotorMovementInput) m.thePlayer.movementInput).forced == simulatedInputs) {
            m.thePlayer.movementInput = ((MotorMovementInput) m.thePlayer.movementInput).delegate;
        }
    }

    @Override
    public int currentOpenWindowId() {
        EntityPlayerSP p = mc().thePlayer;
        if (p == null || p.openContainer == null) {
            return 0;
        }
        return p.openContainer.windowId;
    }

    @Override
    public String currentOpenContainerType() {
        EntityPlayerSP p = mc().thePlayer;
        if (p == null || p.openContainer == null) {
            return "";
        }
        String raw = p.openContainer.getClass().getName();
        return windows == null ? raw : windows.verifiedType(raw);
    }

    @Override
    public List<SlotSnapshot> readContainerSlots(int windowId) {
        EntityPlayerSP p = mc().thePlayer;
        if (p == null || p.openContainer == null || p.openContainer.windowId != windowId) {
            return Collections.emptyList();
        }
        Container container = p.openContainer;
        @SuppressWarnings("unchecked")
        List<Slot> slots = (List<Slot>) container.inventorySlots;
        List<SlotSnapshot> out = new ArrayList<SlotSnapshot>(slots.size());
        for (int i = 0; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            if (slot == null || slot.inventory == p.inventory || windows != null && windows.machine()
                && MachineStorageWindow.playerSlot(slot,p.inventory)) {
                continue;
            }
            if (VisibleWindowSource.TYPE.equals(container.getClass().getName()) && ModularWindowLayout.playerSlot(slot)) {
                continue;
            }
            out.add(toSlotSnapshot(slot.slotNumber, slot.getStack()));
        }
        return Collections.unmodifiableList(out);
    }

    @Override
    public int playerWindowSlot(int windowId, int inventoryIndex) {
        EntityPlayerSP player = mc().thePlayer;
        if (windows != null && windows.machine() && player != null && player.openContainer != null
            && player.openContainer.windowId == windowId) {
            int number = -1;
            for (Object obj : player.openContainer.inventorySlots) {
                if (!(obj instanceof Slot)) return -1;
                Slot slot = (Slot)obj;
                if (slot.getSlotIndex() == inventoryIndex && MachineStorageWindow.playerSlot(slot, player.inventory)) {
                    if (number >= 0) return -1;
                    number = slot.slotNumber;
                }
            }
            return number;
        }
        return player == null ? -1 : playerWindowSlot(player.openContainer, player.inventory, windowId, inventoryIndex);
    }

    /**
     * Adapted from GTNHRTS 0.1.16 HeadlessContainerHelper and ContainerSlotAdapter.
     * Never fall back to an inventory index when the window mapping cannot be proven.
     */
    public static int playerWindowSlot(Container container, InventoryPlayer playerInventory, int windowId, int inventoryIndex) {
        if (container == null || container.inventorySlots == null || windowId <= 0 || windowId > 255
            || container.windowId != windowId || playerInventory == null || playerInventory.mainInventory == null
            || inventoryIndex < 0 || inventoryIndex >= Math.min(MAIN_INVENTORY_SIZE, playerInventory.mainInventory.length)) {
            return -1;
        }
        int match = -1;
        for (int i = 0; i < container.inventorySlots.size(); i++) {
            Object entry = container.inventorySlots.get(i);
            if (!(entry instanceof Slot)) return -1;
            Slot slot = (Slot) entry;
            if (slot.slotNumber != i) return -1;
            boolean wrapped = VisibleWindowSource.TYPE.equals(container.getClass().getName())
                && playerInventory.player != null && ModularWindowLayout.playerSlot(slot)
                && ModularWindowLayout.belongsTo(slot, playerInventory.player);
            if ((slot.inventory == playerInventory || wrapped) && slot.getSlotIndex() == inventoryIndex) {
                if (match >= 0) return -1;
                match = slot.slotNumber;
            }
        }
        return match;
    }

    @Override
    public Map<Integer, Integer> backingSlots(int windowId, TargetRef target) {
        if (windows != null && windows.machine() && windows.matches(windowId,target)) return windows.backingSlots();
        EntityPlayerSP player = mc().thePlayer;
        if (player == null || player.openContainer == null || player.openContainer.windowId != windowId
            || !supportsProtocolAdapter(ModularUiProtocolAdapter.ADAPTER_ID)) return Collections.emptyMap();
        return ModularUiProtocolAdapter.backingSlots(player.openContainer, target.position());
    }

    @Override
    public List<SlotSnapshot> readPlayerInventorySlots() {
        EntityPlayerSP p = mc().thePlayer;
        if (p == null || p.inventory == null || p.inventory.mainInventory == null) {
            return Collections.emptyList();
        }
        return copySlots(p.inventory.mainInventory, MAIN_INVENTORY_SIZE);
    }

    private List<SlotSnapshot> copySlots(ItemStack[] stacks, int limit) {
        int size = Math.min(limit, stacks.length);
        List<SlotSnapshot> out = new ArrayList<SlotSnapshot>(size);
        for (int i = 0; i < size; i++) {
            out.add(toSlotSnapshot(i, stacks[i]));
        }
        return Collections.unmodifiableList(out);
    }

    @Override
    public Optional<PlayerFieldState> capturePlayerFieldState(DimensionId dimension) {
        if (Thread.currentThread() != clientThread) {
            throw new IllegalStateException("玩家现场采样只能在客户端主线程执行");
        }
        Minecraft client = mc();
        EntityPlayerSP player = client == null ? null : client.thePlayer;
        if (player == null || client.theWorld == null || player.worldObj != client.theWorld
            || client.theWorld.provider == null || dimension == null
            || client.theWorld.provider.dimensionId != dimension.value() || player.dimension != dimension.value()) {
            return Optional.empty();
        }
        InventoryPlayer inventory = player.inventory;
        if (inventory == null || inventory.mainInventory == null || inventory.mainInventory.length < MAIN_INVENTORY_SIZE
            || inventory.armorInventory == null || inventory.currentItem < 0 || inventory.currentItem > 8) {
            return Optional.empty();
        }
        Vec3d position = playerExactPosition();
        return Optional.of(new PlayerFieldState(dimension, playerFeet(), position.x(), position.y(), position.z(),
            player.rotationYaw, player.rotationPitch, inventory.currentItem,
            copySlots(inventory.mainInventory, MAIN_INVENTORY_SIZE),
            copySlots(inventory.armorInventory, inventory.armorInventory.length),
            toSlotSnapshot(0, inventory.getItemStack())));
    }

    @Override
    public SlotSnapshot readCursorSlot() {
        EntityPlayerSP p = mc().thePlayer;
        if (p == null || p.inventory == null) {
            return SlotSnapshot.unknown(0);
        }
        return toSlotSnapshot(0, p.inventory.getItemStack());
    }

    @Override
    public Optional<DirectStorageSnapshot> readDirectBlockStorage(BlockPos3 position) {
        return blocks == null ? Optional.empty() : blocks.read(position);
    }

    private static UnsupportedOperationException unverified() {
        return new UnsupportedOperationException("未验证真实交互协议，禁止发送");
    }

    @Override
    public void sendOpenContainerRightClick(BlockPos3 position, BlockFace face, boolean forceSneak) {
        if (windows == null || forceSneak) throw unverified();
        windows.open(position, face);
    }

    @Override
    public short sendWindowClick(int windowId, int slotIndex, int button, int mode) {
        if (windows == null) throw unverified();
        return windows.click(windowId, slotIndex, button, mode);
    }

    @Override
    public void sendCloseWindow(int windowId) {
        if (windows == null) throw unverified();
        windows.close(windowId);
    }

    @Override
    public void sendRightClickBlock(BlockPos3 position, BlockFace face, boolean forceSneak) {
        throw unverified();
    }

    @Override
    public int selectedHotbarSlot() {
        Minecraft game = mc();
        return game.thePlayer == null || game.currentScreen != null || !game.inGameHasFocus ? -1
            : game.thePlayer.inventory.currentItem;
    }

    @Override
    public void sendSelectHotbarSlot(int hotbarSlot) {
        if (Thread.currentThread() != clientThread || selectedHotbarSlot() < 0 || hotbarSlot < 0 || hotbarSlot >= 9) {
            throw new IllegalStateException("无法切换本地选中格");
        }
        // The next ordinary controller tick syncs held selection. Calling updateController here
        // would also drain the network queue recursively during permit consumption.
        mc().thePlayer.inventory.currentItem = hotbarSlot;
    }

    @Override
    public void sendPlaceBlock(BlockPos3 position, BlockFace face, boolean forceSneak) {
        throw unverified();
    }

    @Override
    public String sendCustomProtocolTransfer(
        String adapterId, int windowId, TargetRef targetRef, Map<String, String> parameters) {
        if (windows != null && Ae2TerminalProtocolAdapter.ADAPTER_ID.equals(adapterId)
            && "FILL_CARRIER".equals(parameters.get("operationDirection"))) {
            windows.fillCarrier(windowId,targetRef,parameters);
            return "await-server-fill";
        }
        if (windows != null && Ae2TerminalProtocolAdapter.ADAPTER_ID.equals(adapterId)
            && "TAKE_SINGLE".equals(parameters.get("operationDirection"))) {
            windows.takeOne(windowId,targetRef,
                com.gtnhflow.platform.motor.container.AtomicExecutionCoordinator.parseItemKey(parameters));
            return "await-server-hand";
        }
        throw unverified();
    }

    @Override
    public void sendDirectBlockInteraction(
        String adapterId, BlockPos3 position, BlockFace face, Map<String, String> parameters) {
        if (blocks == null) throw unverified();
        blocks.send(adapterId, position, face, parameters);
    }

    private void attachMovementWrapperIfNeeded() {
        EntityPlayerSP p = mc().thePlayer;
        if (p == null) {
            return;
        }
        if (!(p.movementInput instanceof MotorMovementInput)) {
            p.movementInput = new MotorMovementInput(p.movementInput, simulatedInputs);
        }
    }

    private SlotSnapshot toSlotSnapshot(int slotIndex, ItemStack stack) {
        if (stack == null) {
            return SlotSnapshot.empty(slotIndex);
        }
        if (stack.stackSize < 0) {
            return SlotSnapshot.unknown(slotIndex);
        }
        Optional<ItemKey> key;
        try {
            key = itemIdentity.apply(stack);
        } catch (RuntimeException unavailable) {
            return SlotSnapshot.unknown(slotIndex);
        }
        if (key == null || !key.isPresent()) {
            return SlotSnapshot.unknown(slotIndex);
        }
        return stack.stackSize == 0 ? SlotSnapshot.zeroQuantity(slotIndex, key.get())
            : SlotSnapshot.occupied(slotIndex, key.get(), stack.stackSize);
    }

    private static final class MotorMovementInput extends MovementInput {

        private final MovementInput delegate;
        private final Map<SimulatedInput, Boolean> forced;

        MotorMovementInput(MovementInput delegate, Map<SimulatedInput, Boolean> forced) {
            this.delegate = delegate;
            this.forced = forced;
        }

        @Override
        public void updatePlayerMoveState() {
            if (delegate != null) {
                delegate.updatePlayerMoveState();
                this.moveStrafe = delegate.moveStrafe;
                this.moveForward = delegate.moveForward;
                this.jump = delegate.jump;
                this.sneak = delegate.sneak;
            } else {
                this.moveStrafe = 0.0F;
                this.moveForward = 0.0F;
                this.jump = false;
                this.sneak = false;
            }
            if (moveForward != 0 || moveStrafe != 0 || jump || sneak) {
                return;
            }
            if (Boolean.TRUE.equals(forced.get(SimulatedInput.MOVE_FORWARD))) {
                this.moveForward = 1.0F;
            } else if (Boolean.TRUE.equals(forced.get(SimulatedInput.MOVE_BACK))) {
                this.moveForward = -1.0F;
            }
            if (Boolean.TRUE.equals(forced.get(SimulatedInput.MOVE_LEFT))) {
                this.moveStrafe = 1.0F;
            } else if (Boolean.TRUE.equals(forced.get(SimulatedInput.MOVE_RIGHT))) {
                this.moveStrafe = -1.0F;
            }
            if (Boolean.TRUE.equals(forced.get(SimulatedInput.JUMP))) {
                this.jump = true;
            }
            if (Boolean.TRUE.equals(forced.get(SimulatedInput.SNEAK))) {
                this.sneak = true;
                this.moveStrafe = (float) (this.moveStrafe * 0.3D);
                this.moveForward = (float) (this.moveForward * 0.3D);
            }
        }
    }
}
