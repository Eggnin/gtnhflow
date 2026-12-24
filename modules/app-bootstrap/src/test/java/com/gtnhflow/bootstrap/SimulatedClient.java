package com.gtnhflow.bootstrap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.platform.motor.MotorPlayerController;
import com.gtnhflow.platform.motor.MotorWorldTopology;
import com.gtnhflow.platform.motor.nav.Rotation;
import com.gtnhflow.platform.perception.PhysicalBlockInfo;
import com.gtnhflow.platform.perception.WorldProbeAccess;

/** Simulates only the game boundary. Sending a packet never mutates slots or invents receipts. */
final class SimulatedClient implements MotorPlayerController, WorldProbeAccess {

    static final BlockPos3 CHEST = new BlockPos3(2, 64, 0);
    static final BlockPos3 OTHER = new BlockPos3(0, 64, 2);
    static final ItemKey ITEM = new ItemKey("minecraft:iron_ingot", 0);
    static final String TYPE = "net.minecraft.inventory.ContainerChest";

    long instance = 1;
    double playerX = 0.5;
    boolean verifiedWindow;
    boolean replaceDuringPrecheck;
    int window;
    int opens;
    int closes;
    short transaction = 46;
    final List<Integer> clicks = new ArrayList<>();
    final EnumSet<SimulatedInput> inputs = EnumSet.noneOf(SimulatedInput.class);
    private Rotation rotation = new Rotation(0, 0);
    List<SlotSnapshot> slots = Collections.singletonList(SlotSnapshot.occupied(0, ITEM, 1));
    List<SlotSnapshot> inventory = inventory(SlotSnapshot.empty(0));
    SlotSnapshot cursor = SlotSnapshot.empty(0);

    static List<SlotSnapshot> inventory(SlotSnapshot first) {
        List<SlotSnapshot> result = new ArrayList<>();
        result.add(first);
        for (int i = 1; i < 36; i++) {
            result.add(SlotSnapshot.empty(i));
        }
        return Collections.unmodifiableList(result);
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
        return windowId == window && index == 0 ? 54 : -1;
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
        return false;
    }

    @Override
    public MotorWorldTopology captureTopologySnapshot(BlockPos3 target, int radius) {
        if (replaceDuringPrecheck) {
            instance++;
            replaceDuringPrecheck = false;
        }
        return new OpenRoom();
    }

    @Override
    public void setSimulatedInput(SimulatedInput input, boolean active) {
        if (active) {
            inputs.add(input);
        } else {
            inputs.remove(input);
        }
    }

    @Override
    public void applySmoothLook(Rotation desired, float maxTurn) {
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
        return ++transaction;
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

    private static final class OpenRoom implements MotorWorldTopology {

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
