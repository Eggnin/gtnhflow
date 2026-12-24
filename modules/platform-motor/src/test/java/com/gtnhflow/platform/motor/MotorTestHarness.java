package com.gtnhflow.platform.motor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.internal.motor.ControlLeaseReport;
import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.internal.motor.MotorReportListener;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.AtomicResourceScope;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.permit.LeaseRenewalStatus;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.action.ExecutionMode;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.motor.adapter.Ae2TerminalProtocolAdapter;
import com.gtnhflow.platform.motor.adapter.DirectBlockStorageAdapter;
import com.gtnhflow.platform.motor.adapter.ModularUiProtocolAdapter;
import com.gtnhflow.platform.motor.adapter.NeiOverlayProtocolAdapter;
import com.gtnhflow.platform.motor.container.ProtocolAdapter;
import com.gtnhflow.platform.motor.nav.Rotation;

/**
 * Deterministic headless test harness for M01–M06 acceptance suites.
 */
final class MotorTestHarness {

    static final long TICK_NANOS = 50_000_000L;

    private MotorTestHarness() {}

    static List<ProtocolAdapter> availableTestAdapters() {
        List<ProtocolAdapter> list = new ArrayList<ProtocolAdapter>();
        list.add(new Ae2TerminalProtocolAdapter(true));
        list.add(new ModularUiProtocolAdapter(true));
        list.add(new NeiOverlayProtocolAdapter(true));
        list.add(new DirectBlockStorageAdapter(DirectBlockStorageAdapter.ADAPTER_STORAGE_DRAWERS, true));
        list.add(new DirectBlockStorageAdapter(DirectBlockStorageAdapter.ADAPTER_JABBA_BARREL, true));
        list.add(new DirectBlockStorageAdapter(DirectBlockStorageAdapter.ADAPTER_GT_CHEST, true));
        list.add(new DirectBlockStorageAdapter(DirectBlockStorageAdapter.ADAPTER_GT_TANK, true));
        return list;
    }

    static TargetRef target(SessionId sessionId, BlockPos3 pos, String resourceId) {
        DimensionId dim = new DimensionId(0);
        return new TargetRef(
            sessionId,
            dim,
            pos,
            null,
            1L,
            new ResourceKey("block", dim, resourceId));
    }

    static ActionRequest atomicRequest(
        String actionId,
        TaskId taskId,
        ActionKind kind,
        TargetRef targetRef,
        ContainerSessionId containerSessionId,
        Map<String, String> params) {
        String direction = params.get(MotorParameterKeys.OPERATION_DIRECTION);
        AccessCapability capability = kind == ActionKind.CONTAINER_CLICK || kind == ActionKind.ATOMIC_TRANSFER
            ? (MotorParameterKeys.DIR_DEPOSIT.equals(direction) || MotorParameterKeys.DIR_DIRECT_INSERT.equals(direction)
                ? AccessCapability.INSERT : AccessCapability.EXTRACT)
            : AccessCapability.OPEN;
        return atomicRequest(actionId, taskId, kind, targetRef, containerSessionId, params, capability);
    }

    static ActionRequest atomicRequest(
        String actionId, TaskId taskId, ActionKind kind, TargetRef targetRef, ContainerSessionId containerSessionId,
        Map<String, String> params, AccessCapability capability) {
        return atomicRequest(actionId, taskId, kind, targetRef, containerSessionId, params, capability,
            Collections.emptySet());
    }

    /** Native requests must explicitly declare participating slots. G03 only adds them for standard quick moves. */
    static ActionRequest inventoryTransfer(String id, TaskId task, TargetRef target, ContainerSessionId window,
        Map<String, String> params, AccessCapability capability) {
        Set<ResourceKey> inventory = new HashSet<>();
        for (int i = 0; i < 36; i++) inventory.add(playerSlot(i));
        return atomicRequest(id, task, ActionKind.ATOMIC_TRANSFER, target, window, params, capability, inventory);
    }

    private static ActionRequest atomicRequest(
        String actionId, TaskId taskId, ActionKind kind, TargetRef targetRef, ContainerSessionId containerSessionId,
        Map<String, String> params, AccessCapability capability, Set<ResourceKey> resources) {
        return new ActionRequest(
            new ActionId(actionId),
            taskId,
            TaskGeneration.INITIAL,
            new StepId("step-" + actionId),
            "test.plugin",
            kind,
            ExecutionMode.ATOMIC_PERMIT,
            targetRef,
            capability,
            containerSessionId,
            EvidenceRequirement.NONE,
            resources,
            params,
            0L);
    }

    static ActionRequest leaseRequest(
        String actionId,
        TaskId taskId,
        ActionKind kind,
        TargetRef targetRef,
        Map<String, String> params) {
        return new ActionRequest(
            new ActionId(actionId),
            taskId,
            TaskGeneration.INITIAL,
            new StepId("step-" + actionId),
            "test.plugin",
            kind,
            ExecutionMode.CONTINUOUS_LEASE,
            targetRef,
            AccessCapability.VIEW,
            null,
            EvidenceRequirement.NONE,
            Collections.<ResourceKey>emptySet(),
            params,
            0L);
    }

    static ActionPermit permitFrom(ActionRequest req, FakeMotorClock clock) {
        Map<ResourceKey, ResourceKey> locks = new LinkedHashMap<>();
        for (ResourceKey key : req.requiredResources()) locks.put(key, key);
        String direction = req.parameters().get(MotorParameterKeys.OPERATION_DIRECTION);
        boolean place = MotorParameterKeys.DIR_PLACE_FROM_CURSOR.equalsIgnoreCase(direction);
        if (req.actionKind() == ActionKind.CONTAINER_CLICK
            && (MotorParameterKeys.DIR_PICKUP_TO_CURSOR.equalsIgnoreCase(direction) || place)) {
            locks.put(CURSOR, CURSOR);
            if (place) {
                String destination = req.parameters().get(MotorParameterKeys.TARGET_SLOT);
                ResourceKey slot = new ResourceKey("player", new DimensionId(0), "slot:" + destination);
                locks.put(slot, slot);
            }
        } else if (req.actionKind() == ActionKind.CONTAINER_CLICK) {
            for (int i = 0; i < 36; i++) locks.put(playerSlot(i), playerSlot(i));
        }
        Set<ResourceKey> effects = new HashSet<>(locks.values());
        if (place) effects.remove(req.targetRef().resourceKey());
        return scopedPermit(req, clock, locks, effects);
    }

    static final ResourceKey CURSOR = new ResourceKey("player", new DimensionId(0), "cursor");

    static ResourceKey playerSlot(int index) {
        return new ResourceKey("player", new DimensionId(0), "slot:" + index);
    }

    static ActionPermit scopedPermit(ActionRequest req, FakeMotorClock clock, Map<ResourceKey, ResourceKey> locks,
        Set<ResourceKey> effects) {
        long now = clock.monotonicNanos();
        return new ActionPermit("permit-" + req.actionId().value(), req, new AtomicResourceScope(locks, effects),
            now, now + 5_000_000_000L);
    }

    static ControlLease leaseFrom(
        String leaseId,
        ActionRequest req,
        int maxTicks,
        FakeMotorClock clock) {
        long now = clock.monotonicNanos();
        return new ControlLease(
            leaseId,
            req.targetRef().sessionId(),
            req.taskId(),
            req.generation(),
            req.actionKind(),
            req.targetRef(),
            maxTicks,
            now,
            now + (long) maxTicks * TICK_NANOS,
            req.parameters());
    }

    static List<SlotSnapshot> emptyPlayerInventory(int size) {
        List<SlotSnapshot> slots = new ArrayList<SlotSnapshot>(size);
        for (int i = 0; i < size; i++) {
            slots.add(SlotSnapshot.empty(i));
        }
        return slots;
    }

    static final class FakeMotorClock implements MotorClock {

        private long monotonicNanos = 1_000_000_000L;
        private long epochMillis = 1_700_000_000_000L;
        private long clientTick = 1L;

        @Override
        public long monotonicNanos() {
            return monotonicNanos;
        }

        @Override
        public long epochMillis() {
            return epochMillis;
        }

        @Override
        public long clientTick() {
            return clientTick;
        }

        void advanceTicks(int ticks) {
            clientTick += ticks;
            monotonicNanos += (long) ticks * TICK_NANOS;
            epochMillis += (long) ticks * 50L;
        }

        void advanceMillis(long millis) {
            monotonicNanos += millis * 1_000_000L;
            epochMillis += millis;
            clientTick += millis / 50L;
        }
    }

    static final class GridWorldTopology implements MotorWorldTopology {

        private final Set<BlockPos3> solids = new HashSet<BlockPos3>();
        private final Set<BlockPos3> doorways = new HashSet<BlockPos3>();
        private final Set<BlockPos3> water = new HashSet<BlockPos3>();

        void markWater(BlockPos3 pos) {
            water.add(pos);
        }

        void markDoorway(int x, int y, int z) {
            doorways.add(new BlockPos3(x, y, z));
        }

        @Override
        public boolean isDoorOrGate(int x, int y, int z) {
            return doorways.contains(new BlockPos3(x, y, z));
        }
        private final Set<BlockPos3> ladders = new HashSet<BlockPos3>();
        private final Set<BlockPos3> stairs = new HashSet<BlockPos3>();
        private final Set<BlockPos3> bottomSlabs = new HashSet<BlockPos3>();
        private final Set<BlockPos3> hazards = new HashSet<BlockPos3>();
        private final Set<BlockPos3> lidBlockers = new HashSet<BlockPos3>();
        private final Map<BlockPos3, ChestKind> chests = new HashMap<BlockPos3, ChestKind>();
        private int minLoadedX = -64;
        private int maxLoadedX = 256;
        private int minLoadedZ = -64;
        private int maxLoadedZ = 256;
        private boolean legalFlight;

        GridWorldTopology withFlatFloor(int y, int minX, int maxX, int minZ, int maxZ) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    solids.add(new BlockPos3(x, y, z));
                }
            }
            return this;
        }

        GridWorldTopology withSolid(int x, int y, int z) {
            solids.add(new BlockPos3(x, y, z));
            lidBlockers.add(new BlockPos3(x, y, z));
            return this;
        }

        GridWorldTopology withSolid(BlockPos3 pos) {
            return withSolid(pos.x(), pos.y(), pos.z());
        }

        GridWorldTopology withChest(BlockPos3 pos, ChestKind kind) {
            solids.add(pos);
            chests.put(pos, kind);
            return this;
        }

        GridWorldTopology withLadder(int x, int y, int z) {
            ladders.add(new BlockPos3(x, y, z));
            return this;
        }

        GridWorldTopology withStair(int x, int y, int z) {
            solids.add(new BlockPos3(x, y, z));
            stairs.add(new BlockPos3(x, y, z));
            return this;
        }

        GridWorldTopology withBottomSlab(int x, int y, int z) {
            solids.add(new BlockPos3(x, y, z));
            bottomSlabs.add(new BlockPos3(x, y, z));
            return this;
        }

        GridWorldTopology withLoadedBounds(int minX, int maxX, int minZ, int maxZ) {
            this.minLoadedX = minX;
            this.maxLoadedX = maxX;
            this.minLoadedZ = minZ;
            this.maxLoadedZ = maxZ;
            return this;
        }

        GridWorldTopology withLegalFlight(boolean canFly) {
            this.legalFlight = canFly;
            return this;
        }

        @Override
        public boolean isLoaded(int x, int z) {
            return x >= minLoadedX && x <= maxLoadedX && z >= minLoadedZ && z <= maxLoadedZ;
        }

        @Override
        public boolean canWalkOn(int x, int y, int z) {
            if (!isLoaded(x, z)) {
                return false;
            }
            BlockPos3 p = new BlockPos3(x, y, z);
            return solids.contains(p) || ladders.contains(p);
        }

        @Override
        public boolean canWalkThrough(int x, int y, int z) {
            if (!isLoaded(x, z)) {
                return false;
            }
            BlockPos3 p = new BlockPos3(x, y, z);
            if (hazards.contains(p)) {
                return false;
            }
            return !solids.contains(p);
        }

        @Override
        public boolean isWater(int x, int y, int z) {
            return water.contains(new BlockPos3(x, y, z));
        }

        @Override
        public boolean isClimbable(int x, int y, int z) {
            return ladders.contains(new BlockPos3(x, y, z));
        }

        @Override
        public boolean isStair(int x, int y, int z) {
            return stairs.contains(new BlockPos3(x, y, z));
        }

        @Override
        public boolean isBottomSlab(int x, int y, int z) {
            return bottomSlabs.contains(new BlockPos3(x, y, z));
        }

        @Override
        public boolean isDangerous(int x, int y, int z) {
            return hazards.contains(new BlockPos3(x, y, z));
        }

        @Override
        public ChestKind chestKindAt(int x, int y, int z) {
            ChestKind k = chests.get(new BlockPos3(x, y, z));
            return k != null ? k : ChestKind.NONE;
        }

        @Override
        public boolean blocksChestLidAt(int x, int y, int z) {
            if (!isLoaded(x, z)) {
                return true;
            }
            return lidBlockers.contains(new BlockPos3(x, y, z));
        }

        @Override
        public boolean hasLineOfSightToFace(
            double eyeX,
            double eyeY,
            double eyeZ,
            BlockPos3 target,
            BlockFace face,
            double maxReach) {
            if (!isLoaded(target.x(), target.z())) {
                return false;
            }
            double fx = target.x() + 0.5D + face.dx() * 0.5D;
            double fy = target.y() + 0.5D + face.dy() * 0.5D;
            double fz = target.z() + 0.5D + face.dz() * 0.5D;
            double dx = fx - eyeX;
            double dy = fy - eyeY;
            double dz = fz - eyeZ;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist > maxReach) {
                return false;
            }
            // Ray must approach face from outside
            double dot = dx * face.dx() + dy * face.dy() + dz * face.dz();
            if (dot > 0.05D) {
                return false;
            }
            // Sample intermediate points along ray to ensure no blocking solid cell
            int steps = Math.max(4, (int) Math.ceil(dist * 6.0D));
            for (int i = 1; i < steps; i++) {
                double t = (double) i / (double) steps;
                int bx = (int) Math.floor(eyeX + dx * t);
                int by = (int) Math.floor(eyeY + dy * t);
                int bz = (int) Math.floor(eyeZ + dz * t);
                if (bx == target.x() && by == target.y() && bz == target.z()) {
                    continue;
                }
                if (!canWalkThrough(bx, by, bz)) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public boolean canPlayerLegallyFly() {
            return legalFlight;
        }
    }

    static final class FakeMotorPlayerController implements MotorPlayerController {

        boolean worldLoaded = true;
        boolean verifiedWindow = true;
        int lastWindowSlot = -1;
        int lastClickMode = -1;

        @Override
        public boolean supportsVerifiedWindowProtocol() {
            return verifiedWindow;
        }

        @Override
        public boolean supportsProtocolAdapter(String adapterId) {
            return true;
        }

        boolean playerSlotMappingAvailable = true;

        @Override
        public int playerWindowSlot(int windowId, int index) {
            return playerSlotMappingAvailable && windowId == openWindowId && index >= 0 && index < 36
                ? containerSlots.size() + (index < 9 ? 27 + index : index - 9) : -1;
        }

        MotorWorldTopology topology;
        BlockPos3 feet = new BlockPos3(0, 64, 0);
        Vec3d exactPos = new Vec3d(0.5D, 64.0D, 0.5D);
        Rotation rotation = new Rotation(0.0F, 0.0F);
        boolean onGround = true;
        boolean manualInputActive;
        double reachDistance = 4.5D;

        final Map<SimulatedInput, Boolean> activeInputs = new LinkedHashMap<SimulatedInput, Boolean>();
        int releaseInputsCallCount;
        String lastReleaseReason = "";

        int openWindowId;
        String openContainerType = "";
        List<SlotSnapshot> containerSlots = Collections.emptyList();
        List<SlotSnapshot> playerInventorySlots = emptyPlayerInventory(36);
        SlotSnapshot cursorSlot = SlotSnapshot.empty(0);
        DirectStorageSnapshot directStorage = new DirectStorageSnapshot(
            Collections.<SlotSnapshot>emptyList(),
            Collections.<com.gtnhflow.api.publicapi.model.FluidSlotSnapshot>emptyList());

        int openRightClickCount;
        int windowClickCount;
        int closeWindowCount;
        int customTransferCount;
        int directBlockClickCount;
        short nextActionNumber = 1;
        RuntimeException failNextClickWith;
        RuntimeException failNextCapture;
        RuntimeException releaseFailure;
        int failInventoryReadAt;

        FakeMotorPlayerController(MotorWorldTopology topology) {
            this.topology = topology;
        }

        void moveTo(double x, double y, double z) {
            this.exactPos = new Vec3d(x, y, z);
            this.feet = new BlockPos3((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        }

        void moveTo(BlockPos3 pos) {
            moveTo(pos.x() + 0.5D, pos.y(), pos.z() + 0.5D);
        }

        void simulateOneWalkTickToward(double speedPerTick) {
            if (!Boolean.TRUE.equals(activeInputs.get(SimulatedInput.MOVE_FORWARD))) {
                return;
            }
            double yawRad = Math.toRadians(rotation.yaw());
            double nx = exactPos.x() - Math.sin(yawRad) * speedPerTick;
            double nz = exactPos.z() + Math.cos(yawRad) * speedPerTick;
            double ny = exactPos.y();
            if (Boolean.TRUE.equals(activeInputs.get(SimulatedInput.JUMP))) {
                ny += 1.0D;
            }
            moveTo(nx, ny, nz);
        }

        @Override
        public boolean isWorldLoaded() {
            return worldLoaded;
        }

        @Override
        public BlockPos3 playerFeet() {
            return feet;
        }

        @Override
        public Vec3d playerExactPosition() {
            return exactPos;
        }

        @Override
        public Vec3d playerEyePosition() {
            return new Vec3d(exactPos.x(), exactPos.y() + 1.62D, exactPos.z());
        }

        @Override
        public Rotation playerRotation() {
            return rotation;
        }

        @Override
        public boolean isOnGround() {
            return onGround;
        }

        @Override
        public boolean isInWater() {
            return topology != null && topology.isWater(feet.x(), feet.y(), feet.z());
        }

        @Override
        public boolean isOnLadder() {
            return topology != null && topology.isClimbable(feet.x(), feet.y(), feet.z());
        }

        @Override
        public boolean isNativeFlying() {
            return topology != null && topology.canPlayerLegallyFly();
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
            return 0.0D;
        }

        @Override
        public double motionY() {
            return 0.0D;
        }

        @Override
        public double motionZ() {
            return 0.0D;
        }

        @Override
        public double blockReachDistance() {
            return reachDistance;
        }

        @Override
        public boolean hasManualPlayerInput() {
            return manualInputActive;
        }

        @Override
        public MotorWorldTopology captureTopologySnapshot(BlockPos3 targetHint, int chunkRadius) {
            if (failNextCapture != null) {
                RuntimeException ex = failNextCapture;
                failNextCapture = null;
                throw ex;
            }
            return topology;
        }

        @Override
        public void setSimulatedInput(SimulatedInput input, boolean active) {
            if (active) {
                activeInputs.put(input, Boolean.TRUE);
            } else {
                activeInputs.remove(input);
            }
        }

        @Override
        public void applySmoothLook(Rotation targetRotation, float maxTurnDegreesPerTick) {
            this.rotation = Rotation.stepTowards(this.rotation, targetRotation, maxTurnDegreesPerTick);
        }

        @Override
        public void releaseAllSimulatedInputs(String reason) {
            if (releaseFailure != null) {
                throw releaseFailure;
            }
            activeInputs.clear();
            releaseInputsCallCount++;
            lastReleaseReason = reason;
        }

        @Override
        public int currentOpenWindowId() {
            return openWindowId;
        }

        @Override
        public String currentOpenContainerType() {
            return openContainerType;
        }

        @Override
        public List<SlotSnapshot> readContainerSlots(int windowId) {
            return windowId == openWindowId ? containerSlots : Collections.<SlotSnapshot>emptyList();
        }

        @Override
        public List<SlotSnapshot> readPlayerInventorySlots() {
            if (failInventoryReadAt > 0 && --failInventoryReadAt == 0) {
                throw new IllegalStateException("inventory read failed");
            }
            return playerInventorySlots;
        }

        @Override
        public SlotSnapshot readCursorSlot() {
            return cursorSlot;
        }

        @Override
        public Optional<DirectStorageSnapshot> readDirectBlockStorage(BlockPos3 position) {
            return Optional.ofNullable(directStorage);
        }

        @Override
        public void sendOpenContainerRightClick(BlockPos3 position, BlockFace face, boolean forceSneak) {
            openRightClickCount++;
        }

        @Override
        public short sendWindowClick(int windowId, int slotIndex, int button, int mode) {
            if (failNextClickWith != null) {
                RuntimeException ex = failNextClickWith;
                failNextClickWith = null;
                throw ex;
            }
            lastWindowSlot = slotIndex;
            lastClickMode = mode;
            windowClickCount++;
            return nextActionNumber++;
        }

        @Override
        public void sendCloseWindow(int windowId) {
            closeWindowCount++;
            if (openWindowId == windowId) {
                openWindowId = 0;
                openContainerType = "";
            }
        }

        @Override
        public void sendRightClickBlock(BlockPos3 position, BlockFace face, boolean forceSneak) {
            // no-op
        }

        @Override
        public void sendSelectHotbarSlot(int hotbarSlot) {
            // no-op
        }

        @Override
        public void sendPlaceBlock(BlockPos3 position, BlockFace face, boolean forceSneak) {
            // no-op
        }

        @Override
        public String sendCustomProtocolTransfer(
            String adapterId,
            int windowId,
            TargetRef targetRef,
            Map<String, String> parameters) {
            customTransferCount++;
            return adapterId + "-" + customTransferCount;
        }

        @Override
        public void sendDirectBlockInteraction(
            String adapterId,
            BlockPos3 position,
            BlockFace face,
            Map<String, String> parameters) {
            directBlockClickCount++;
        }
    }

    static final class FakePermitIssuer {

        LeaseRenewalStatus nextRenewalStatus = LeaseRenewalStatus.RENEWED;
        int renewCalls;

        public LeaseRenewalStatus renewLease(ControlLease lease, long nowMonotonicNanos) {
            renewCalls++;
            return nextRenewalStatus;
        }

    }

    static final class RecordingMotorReportListener implements MotorReportListener {

        final List<MotorExecutionReport> atomicReports = new ArrayList<MotorExecutionReport>();
        final List<ControlLeaseReport> leaseReports = new ArrayList<ControlLeaseReport>();

        @Override
        public void onAtomicExecutionReport(MotorExecutionReport report) {
            atomicReports.add(report);
        }

        @Override
        public void onControlLeaseReport(ControlLeaseReport report) {
            leaseReports.add(report);
        }
    }

    static final class RecordingDiagnosticsSink implements DiagnosticsSink {

        final List<DiagnosticsEvent> events = new ArrayList<DiagnosticsEvent>();
        boolean failRecords;

        @Override
        public void openWorldSession(SessionId sessionId, DimensionId dimensionId, long epochMillis) {}

        @Override
        public void closeWorldSession(SessionId sessionId, String reason, long epochMillis) {}

        @Override
        public void openTaskArchive(TaskId taskId, SessionId sessionId, String pluginId, String title, long epochMillis) {}

        @Override
        public void closeTaskArchive(
            TaskId taskId,
            TaskState terminalState,
            String rootCauseCode,
            String summaryText,
            long epochMillis) {}

        @Override
        public void record(DiagnosticsEvent event) {
            if (failRecords) {
                throw new IllegalStateException("sink unavailable");
            }
            events.add(event);
        }

        @Override
        public void submitSnapshot(FieldSnapshotRequest snapshot) {}

        @Override
        public DiagnosticsHealthSnapshot health() {
            return new DiagnosticsHealthSnapshot(DiagnosticsHealthState.HEALTHY, 0, 1024, 0L, null);
        }

        @Override
        public boolean reserveBudget(ActionId actionId, int estimatedEvents) {
            return true;
        }

        @Override
        public void releaseUnusedReservation(ActionId actionId) {}

        @Override
        public Optional<String> activeLogDirectoryPath() {
            return Optional.empty();
        }

        @Override
        public Optional<String> taskArchiveDirectoryPath(TaskId taskId) {
            return Optional.empty();
        }
    }
}
