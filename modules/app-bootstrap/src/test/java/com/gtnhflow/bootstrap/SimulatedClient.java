package com.gtnhflow.bootstrap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.ContainerChest;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import com.gtnhflow.api.publicapi.diagnostics.PlayerFieldState;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.platform.motor.MotorPlayerController;
import com.gtnhflow.platform.motor.MotorWorldTopology;
import com.gtnhflow.platform.motor.adapter.Mc1710MotorPlayerController;
import com.gtnhflow.platform.motor.nav.Rotation;
import com.gtnhflow.platform.perception.PhysicalBlockInfo;
import com.gtnhflow.platform.perception.WorldProbeAccess;

/** Vanilla chest layout and shift-click prediction. World, item identity and server events are simulated. */
class SimulatedClient implements MotorPlayerController, WorldProbeAccess {

    static final BlockPos3 CHEST = new BlockPos3(2, 64, 0);
    static final BlockPos3 OTHER = new BlockPos3(0, 64, 2);
    static final ItemKey ITEM = new ItemKey("minecraft:iron_ingot", 0);
    static final String TYPE = "net.minecraft.inventory.ContainerChest";

    long instance = 1;
    double playerX = 0.5;
    boolean verifiedWindow;
    boolean manualInput;
    boolean replaceDuringPrecheck;
    int window;
    int opens;
    int closes;
    short transaction;
    int fieldCaptures;
    int simulatedInputCalls;
    int lookCalls;
    boolean failCapture;
    Runnable onCapture;
    BlockPos3 doorway;
    final InventoryPlayer backpack = new InventoryPlayer(null);
    final ContainerChest chest;
    private final Item testItem = new Item();
    final List<Integer> clicks = new ArrayList<>();
    final EnumSet<SimulatedInput> inputs = EnumSet.noneOf(SimulatedInput.class);
    private Rotation rotation = new Rotation(0, 0);
    List<SlotSnapshot> slots;
    List<SlotSnapshot> inventory;
    SlotSnapshot cursor;

    SimulatedClient() {
        this(27);
    }

    SimulatedClient(int chestSlots) {
        chest = new ContainerChest(backpack, new InventoryBasic("test", false, chestSlots));
        snapshotChest();
    }

    void openChest(int id, int source) {
        window = chest.windowId = id;
        chest.getSlot(source)
            .putStack(new ItemStack(testItem));
        snapshotChest();
    }

    void snapshotChest() {
        List<SlotSnapshot> contents = new ArrayList<>();
        for (int i = 0; i < chest.getLowerChestInventory()
            .getSizeInventory(); i++) {
            contents.add(
                snapshot(
                    i,
                    chest.getSlot(i)
                        .getStack()));
        }
        slots = Collections.unmodifiableList(contents);
        List<SlotSnapshot> playerSlots = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            playerSlots.add(snapshot(i, backpack.getStackInSlot(i)));
        }
        inventory = Collections.unmodifiableList(playerSlots);
        cursor = snapshot(0, backpack.getItemStack());
    }

    private SlotSnapshot snapshot(int index, ItemStack stack) {
        if (stack == null) {
            return SlotSnapshot.empty(index);
        }
        if (stack.getItem() != testItem) {
            throw new AssertionError("Unexpected item");
        }
        return SlotSnapshot.occupied(index, ITEM, stack.stackSize);
    }

    @Override
    public Optional<PhysicalBlockInfo> inspectBlock(DimensionId dimension, BlockPos3 position) {
        if (!CHEST.equals(position) && !OTHER.equals(position)) {
            return Optional.empty();
        }
        return Optional.of(
            PhysicalBlockInfo.builder(position)
                .blockRegistryName("minecraft:chest")
                .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
                .tileTypeId("Chest")
                .instanceToken(CHEST.equals(position) ? instance : 2)
                .build());
    }

    @Override
    public Optional<BlockPos3> playerPosition() {
        return Optional.of(playerFeet());
    }

    @Override
    public Optional<BlockPos3> crosshairBlockPosition() {
        return Optional.empty();
    }

    @Override
    public boolean isChunkLoaded(DimensionId dimension, int x, int z) {
        return true;
    }

    @Override
    public BlockTopologyState classifyBlock(DimensionId dimension, BlockPos3 position) {
        return inspectBlock(dimension, position).isPresent() ? BlockTopologyState.SOLID : BlockTopologyState.AIR;
    }

    @Override
    public boolean sendActiveWailaRequest(DimensionId dimension, BlockPos3 position) {
        throw new AssertionError("No probe requested");
    }

    @Override
    public boolean isAdapterAvailable(String id) {
        return false;
    }

    @Override
    public Optional<String> adapterUnavailableReason(String id) {
        return Optional.of("No optional adapters in this client");
    }

    @Override
    public boolean isWorldLoaded() {
        return true;
    }

    @Override
    public boolean supportsVerifiedWindowProtocol() {
        return verifiedWindow;
    }

    @Override
    public int playerWindowSlot(int windowId, int index) {
        return window == 0 ? -1 : Mc1710MotorPlayerController.playerWindowSlot(chest, backpack, windowId, index);
    }

    @Override
    public BlockPos3 playerFeet() {
        return new BlockPos3((int) Math.floor(playerX), 64, 0);
    }

    @Override
    public Vec3d playerExactPosition() {
        return new Vec3d(playerX, 64, 0.5);
    }

    @Override
    public Vec3d playerEyePosition() {
        return new Vec3d(playerX, 65.62, 0.5);
    }

    @Override
    public Rotation playerRotation() {
        return rotation;
    }

    @Override
    public boolean isOnGround() {
        return true;
    }

    @Override
    public boolean isInWater() {
        return false;
    }

    @Override
    public boolean isOnLadder() {
        return false;
    }

    @Override
    public boolean isNativeFlying() {
        return false;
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
        return 0;
    }

    @Override
    public double motionY() {
        return 0;
    }

    @Override
    public double motionZ() {
        return 0;
    }

    @Override
    public double blockReachDistance() {
        return 4.5;
    }

    @Override
    public boolean hasManualPlayerInput() {
        return manualInput;
    }

    @Override
    public MotorWorldTopology captureTopologySnapshot(BlockPos3 target, int radius) {
        if (replaceDuringPrecheck) {
            instance++;
            replaceDuringPrecheck = false;
        }
        return new OpenRoom(doorway);
    }

    @Override
    public void setSimulatedInput(SimulatedInput input, boolean active) {
        simulatedInputCalls++;
        if (active) {
            inputs.add(input);
        } else {
            inputs.remove(input);
        }
    }

    @Override
    public void applySmoothLook(Rotation desired, float maxTurn) {
        lookCalls++;
        rotation = Rotation.stepTowards(rotation, desired, maxTurn);
    }

    @Override
    public void releaseAllSimulatedInputs(String reason) {
        inputs.clear();
    }

    @Override
    public int currentOpenWindowId() {
        return window;
    }

    @Override
    public String currentOpenContainerType() {
        return window == 0 ? "" : TYPE;
    }

    @Override
    public List<SlotSnapshot> readContainerSlots(int windowId) {
        return slots;
    }

    @Override
    public List<SlotSnapshot> readPlayerInventorySlots() {
        return inventory;
    }

    @Override
    public Optional<PlayerFieldState> capturePlayerFieldState(DimensionId dimension) {
        fieldCaptures++;
        if (failCapture) throw new IllegalStateException("private-test-text");
        if (onCapture != null) onCapture.run();
        Vec3d pose = playerExactPosition();
        List<SlotSnapshot> armor = new ArrayList<>();
        for (int i = 0; i < backpack.armorInventory.length; i++) {
            armor.add(snapshot(i, backpack.armorInventory[i]));
        }
        return Optional.of(
            new PlayerFieldState(
                dimension,
                playerFeet(),
                pose.x(),
                pose.y(),
                pose.z(),
                rotation.yaw(),
                rotation.pitch(),
                backpack.currentItem,
                inventory,
                armor,
                cursor));
    }

    @Override
    public SlotSnapshot readCursorSlot() {
        return cursor;
    }

    @Override
    public Optional<DirectStorageSnapshot> readDirectBlockStorage(BlockPos3 position) {
        return Optional.empty();
    }

    @Override
    public void sendOpenContainerRightClick(BlockPos3 position, BlockFace face, boolean sneak) {
        opens++;
    }

    @Override
    public short sendWindowClick(int windowId, int slotIndex, int button, int mode) {
        if (windowId != window || window == 0) {
            throw new AssertionError("Wrong window");
        }
        clicks.add(slotIndex);
        transaction = chest.getNextTransactionID(backpack);
        if (mode == 1) {
            if (button != 0 || chest.transferStackInSlot(null, slotIndex) == null) {
                throw new AssertionError("Unexpected shift-click");
            }
            snapshotChest();
        }
        return transaction;
    }

    @Override
    public void sendCloseWindow(int windowId) {
        if (windowId != window || window == 0) {
            throw new AssertionError("Wrong window");
        }
        closes++;
        window = 0;
    }

    @Override
    public void sendRightClickBlock(BlockPos3 position, BlockFace face, boolean sneak) {
        throw new AssertionError("Unexpected right click");
    }

    @Override
    public void sendSelectHotbarSlot(int slot) {
        throw new AssertionError("Unexpected slot selection");
    }

    @Override
    public void sendPlaceBlock(BlockPos3 position, BlockFace face, boolean sneak) {
        throw new AssertionError("Unexpected block placement");
    }

    @Override
    public String sendCustomProtocolTransfer(String id, int windowId, TargetRef target, Map<String, String> params) {
        throw new AssertionError("Unexpected custom protocol");
    }

    @Override
    public void sendDirectBlockInteraction(String id, BlockPos3 position, BlockFace face, Map<String, String> params) {
        throw new AssertionError("Unexpected direct transfer");
    }

    static class OpenRoom implements MotorWorldTopology {

        private final BlockPos3 doorway;

        OpenRoom(BlockPos3 doorway) {
            this.doorway = doorway;
        }

        @Override
        public boolean isDoorOrGate(int x, int y, int z) {
            return new BlockPos3(x, y, z).equals(doorway);
        }

        @Override
        public boolean isLoaded(int x, int z) {
            return true;
        }

        @Override
        public boolean canWalkOn(int x, int y, int z) {
            return y == 63;
        }

        @Override
        public boolean canWalkThrough(int x, int y, int z) {
            return y > 63 && chestKindAt(x, y, z) == ChestKind.NONE;
        }

        @Override
        public ChestKind chestKindAt(int x, int y, int z) {
            BlockPos3 pos = new BlockPos3(x, y, z);
            return CHEST.equals(pos) || OTHER.equals(pos) ? ChestKind.NORMAL_CHEST : ChestKind.NONE;
        }

        @Override
        public boolean isWater(int x, int y, int z) {
            return false;
        }

        @Override
        public boolean isClimbable(int x, int y, int z) {
            return false;
        }

        @Override
        public boolean isDangerous(int x, int y, int z) {
            return false;
        }

        @Override
        public boolean hasLineOfSightToFace(double x, double y, double z, BlockPos3 target, BlockFace face,
            double reach) {
            return new Vec3d(x, y, z).distanceTo(target.x() + 0.5, target.y() + 0.5, target.z() + 0.5) <= reach;
        }
    }
}
