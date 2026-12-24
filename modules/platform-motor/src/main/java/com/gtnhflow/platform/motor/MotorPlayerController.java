package com.gtnhflow.platform.motor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.publicapi.diagnostics.PlayerFieldState;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.motor.container.WindowLayout;
import com.gtnhflow.platform.motor.nav.Rotation;
import com.gtnhflow.platform.motor.container.WindowTransport;
import com.gtnhflow.platform.motor.container.BlockTransferTransport;

/**
 * Pure Java client-side player & packet dispatch SPI implemented by the MC 1.7.10 adapter in
 * production and by deterministic fakes in JUnit 5 tests.
 *
 * <p>All methods MUST be invoked exclusively on the Minecraft client main thread.
 */
public interface MotorPlayerController {

    /** Read-only foreground observations never imply protocol support or ownership. */
    default Optional<WindowLayout.Source> visibleWindows() {
        return Optional.empty();
    }

    /** Explicitly mapped, non-virtual backing indices to physical slots in this exact live window. */
    default Map<Integer, Integer> backingSlots(int windowId, TargetRef target) {
        return java.util.Collections.emptyMap();
    }

    enum SimulatedInput {
        MOVE_FORWARD,
        MOVE_BACK,
        MOVE_LEFT,
        MOVE_RIGHT,
        JUMP,
        SNEAK,
        SPRINT,
        ATTACK_HOLD,
        USE_HOLD
    }

    /**
     * Immutable exact double-precision 3D vector without referencing Minecraft {@code Vec3}.
     */
    final class Vec3d {

        private final double x;
        private final double y;
        private final double z;

        public Vec3d(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public double x() {
            return x;
        }

        public double y() {
            return y;
        }

        public double z() {
            return z;
        }

        public double distanceTo(double ox, double oy, double oz) {
            double dx = x - ox;
            double dy = y - oy;
            double dz = z - oz;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    /**
     * Read-only client-synced direct block storage state (Type C: drawers, barrels, digital chests,
     * fluid tanks).
     */
    final class DirectStorageSnapshot {

        private final List<SlotSnapshot> itemSlots;
        private final List<FluidSlotSnapshot> fluidSlots;

        public DirectStorageSnapshot(List<SlotSnapshot> itemSlots, List<FluidSlotSnapshot> fluidSlots) {
            this.itemSlots = itemSlots == null
                ? java.util.Collections.<SlotSnapshot>emptyList()
                : java.util.Collections.unmodifiableList(new java.util.ArrayList<SlotSnapshot>(itemSlots));
            this.fluidSlots = fluidSlots == null
                ? java.util.Collections.<FluidSlotSnapshot>emptyList()
                : java.util.Collections.unmodifiableList(new java.util.ArrayList<FluidSlotSnapshot>(fluidSlots));
        }

        public List<SlotSnapshot> itemSlots() {
            return itemSlots;
        }

        public List<FluidSlotSnapshot> fluidSlots() {
            return fluidSlots;
        }
    }

    boolean isWorldLoaded();

    /**
     * Only a verified transport that can identify the actual target, window, slots and
     * transaction number may enable automatic container operations.
     */
    default boolean supportsVerifiedWindowProtocol() {
        return false;
    }

    default Optional<WindowTransport> windowTransport() {
        return Optional.empty();
    }

    default Optional<BlockTransferTransport> blockTransfers() { return Optional.empty(); }

    /** Resolves a player inventory index to the actual window slot, never a display position. */
    default int playerWindowSlot(int windowId, int inventoryIndex) {
        return -1;
    }

    /** Live packet transports opt in per adapter after an end-to-end verification. */
    default boolean supportsProtocolAdapter(String adapterId) {
        return false;
    }

    /** A requested distance may tighten the actual controller limit, never relax it. */
    default double effectiveReach(Map<String, String> parameters) {
        double limit = blockReachDistance();
        if (!Double.isFinite(limit) || limit <= 0) {
            return 0;
        }
        String raw = parameters.get(MotorParameterKeys.MAX_REACH);
        if (raw == null) {
            return limit;
        }
        try {
            double value = Double.parseDouble(raw);
            return Double.isFinite(value) && value > 0 ? Math.min(limit, value) : 0;
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    BlockPos3 playerFeet();

    Vec3d playerExactPosition();

    Vec3d playerEyePosition();

    Rotation playerRotation();

    boolean isOnGround();

    boolean isInWater();

    boolean isOnLadder();

    boolean isNativeFlying();

    boolean isJetpackEnabled();

    boolean isHoverEnabled();

    double motionX();

    double motionY();

    double motionZ();

    double blockReachDistance();

    /**
     * Returns {@code true} if the human player pressed a manual movement/camera/cancel key.
     */
    boolean hasManualPlayerInput();

    /**
     * Captures a fresh read-only immutable topology view centered near the player/target.
     */
    MotorWorldTopology captureTopologySnapshot(BlockPos3 targetHint, int chunkRadius);

    void setSimulatedInput(SimulatedInput input, boolean active);

    void applySmoothLook(Rotation targetRotation, float maxTurnDegreesPerTick);

    /**
     * Immediately releases all motor-owned simulated inputs while preserving real player keys.
     */
    void releaseAllSimulatedInputs(String reason);

    /**
     * Currently open container windowId (0 for player personal inventory).
     */
    int currentOpenWindowId();

    /**
     * Simple/canonical type name of the currently open container.
     */
    String currentOpenContainerType();

    /**
     * Reads current client container slot snapshots for {@code windowId}.
     */
    List<SlotSnapshot> readContainerSlots(int windowId);

    /**
     * Reads current client player main inventory slot snapshots (indices 0..35).
     */
    List<SlotSnapshot> readPlayerInventorySlots();

    /** Client-thread evidence for diagnostics only. An unavailable player contributes no synthetic data. */
    default Optional<PlayerFieldState> capturePlayerFieldState(DimensionId dimension) {
        return Optional.empty();
    }

    /**
     * Reads the current item stack held on the player's cursor (slotIndex = 0).
     */
    SlotSnapshot readCursorSlot();

    /**
     * Reads client-synced direct storage state for Type C blocks (drawers, barrels, GT digital chests/tanks).
     */
    Optional<DirectStorageSnapshot> readDirectBlockStorage(BlockPos3 position);

    /**
     * Sends a single standard right-click block packet to request opening a container window.
     */
    void sendOpenContainerRightClick(BlockPos3 position, BlockFace face, boolean forceSneak);

    /**
     * Sends a single standard {@code C0EPacketClickWindow} click and returns its monotonic
     * transaction {@code actionNumber}.
     */
    short sendWindowClick(int windowId, int slotIndex, int button, int mode);

    /**
     * Sends a single standard {@code C0DPacketCloseWindow} for a verified motor-owned window.
     */
    void sendCloseWindow(int windowId);

    /**
     * Sends a single standard right-click on a world block face.
     */
    void sendRightClickBlock(BlockPos3 position, BlockFace face, boolean forceSneak);

    /**
     * Switches the player's active hotbar slot (0..8).
     */
    default int selectedHotbarSlot() { return -1; }
    void sendSelectHotbarSlot(int hotbarSlot);

    /**
     * Sends a single legal block placement click on {@code position}/{@code face}.
     */
    void sendPlaceBlock(BlockPos3 position, BlockFace face, boolean forceSneak);

    /**
     * Dispatches a single verified Type B custom protocol transfer (AE2/MUI/NEI) and returns a
     * correlation token (e.g. transaction id or adapter sequence).
     */
    String sendCustomProtocolTransfer(
        String adapterId,
        int windowId,
        TargetRef targetRef,
        Map<String, String> parameters);

    /**
     * Dispatches a single Type C direct block interaction (StorageDrawers/JABBA/GT chest/tank).
     */
    void sendDirectBlockInteraction(
        String adapterId,
        BlockPos3 position,
        BlockFace face,
        Map<String, String> parameters);
}
