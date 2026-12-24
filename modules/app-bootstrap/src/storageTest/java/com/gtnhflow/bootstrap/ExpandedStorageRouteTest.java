package com.gtnhflow.bootstrap;

import static com.gtnhflow.bootstrap.SimulatedClient.CHEST;
import static com.gtnhflow.bootstrap.SimulatedClient.ITEM;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import net.minecraft.network.play.server.S2FPacketSetSlot;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.FluidWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.perception.StoragePort.Kind;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.feature.storage.StoragePlugin;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.DiagnosticsHealthListener;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.mixins.ContainerWindowBridge;
import com.gtnhflow.platform.motor.container.BlockTransferTransport;
import com.gtnhflow.platform.motor.container.WindowTransport;
import com.gtnhflow.platform.perception.PhysicalBlockInfo;
import com.gtnhflow.platform.perception.WorldPerceptionService;
import com.gtnhflow.platform.ui.adapter.LocalStorageCommand;
import com.gtnhflow.platform.ui.adapter.StorageCommandDriver;

/** Full gate path. Only game state and remote packet delivery are simulated. */
final class ExpandedStorageRouteTest {

    private static final DimensionId DIM = new DimensionId(0);
    private static final FluidKey WATER = new FluidKey("water");
    private static final ItemKey EMPTY = new ItemKey("test:empty", 0);
    private static final ItemKey FULL = new ItemKey("test:water", 0);
    private final Game game = new Game();
    private long now = 1_000_000_000L;
    private final ClientPlatform.Clock clock = new ClientPlatform.Clock(() -> now);
    private BlackBoxDiagnosticsSink diagnostics;
    private ClientPlatform platform;
    private StoragePlugin plugin;
    private TargetRef target;

    @BeforeEach
    void setUp(@TempDir Path dir) {
        diagnostics = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(dir),
            new NioDiagnosticsFileSystem(),
            clock,
            DiagnosticsHealthListener.noop());
        platform = new ClientPlatform(clock, game, game, diagnostics);
        plugin = StorageWiring.register(platform);
        platform.join(new WorldKey(WorldKey.Mode.SINGLEPLAYER, "storage", "player"), DIM, "world");
        game.inventory = new ArrayList<>(game.inventory);
        game.slots = new ArrayList<>(game.slots);
    }

    @AfterEach
    void finish() {
        platform.leave("quit");
        diagnostics.close();
    }

    private TaskState state() {
        return plugin.latest()
            .get()
            .state();
    }

    private void tick() {
        now += 50_000_000L;
        platform.tick();
    }

    private void ticks(int count) {
        for (int i = 0; i < count; i++) tick();
    }

    private ContainerInventorySnapshot authorize(Kind kind) {
        game.kind = kind;
        target = kind == Kind.HANDHELD ? platform.perception.heldStorageTarget()
            .get()
            : platform.perception.resolveTarget(DIM, CHEST, kind == Kind.COVER ? "gt_cover_side_4" : null)
                .get();
        assertTrue(platform.perception.mayGrantLocalWithdrawal(target));
        assertTrue(
            platform.runtime.storageViews()
                .allowWithdrawal(target));
        assertTrue(
            platform.perception.evaluateSpatialAccess(target, AccessCapability.EXTRACT)
                .allowed());
        if (kind == Kind.TANK || kind == Kind.TANK_WINDOW || kind == Kind.FLUID_DRAWER) {
            game.inventory.set(0, SlotSnapshot.occupied(0, EMPTY, 1));
            return platform.perception.ingestVisibleInventory(target, Collections.emptyList(), game.fluids())
                .get();
        }
        return platform.perception.ingestVisibleInventory(target, game.stock(), Collections.emptyList())
            .get();
    }

    private void request(Kind kind, int n) {
        ContainerInventorySnapshot stock = authorize(kind);
        plugin.submit(new StorageWithdrawalRequest(target, stock.stamp(), ITEM, n));
    }

    private void fill(Kind kind) {
        ContainerInventorySnapshot tank = authorize(kind);
        plugin.fill(new FluidWithdrawalRequest(target, tank.stamp(), WATER, 1000));
    }

    private void open() {
        for (int t = 0; t < 25 && game.opens == 0 && !state().isTerminal(); t++) tick();
        assertEquals(
            1,
            game.opens,
            () -> plugin.latest()
                .toString());
        platform.motor.onWindowOpen(new ContainerWindowEvent(0, game.type, null, now));
        game.window = game.chest.windowId = 7;
        platform.motor.onWindowContentsApplied(7, game.slots.size() + 36, now);
        platform.motor.onCursorApplied(true, now);
        assertTrue(game.hidden);
    }

    private void complete() {
        for (int t = 0; t < 180 && !state().isTerminal() && state() != TaskState.RECONCILING; t++) {
            int before = game.clicks.size();
            int sends = game.sends;
            tick();
            if (game.sends > sends && game.networkWindow()) {
                game.cursor = game.fillHand ? SlotSnapshot.occupied(0, FULL, 1)
                    : SlotSnapshot.occupied(0, ITEM, game.cursor.count() + 1);
                ContainerWindowBridge.afterNativeHand(now);
            }
            if (game.clicks.size() > before) ContainerWindowBridge
                .onConfirmTransaction(new S32PacketConfirmTransaction(game.window, game.transaction, true), now);
        }
        assertEquals(
            TaskState.SUCCEEDED,
            state(),
            () -> plugin.latest()
                .toString());
        assertEquals(1, game.closes);
        assertEquals(SlotSnapshot.empty(0), game.cursor);
        assertEquals(
            0,
            platform.runtime.resourceLockManager()
                .activeLockCount());
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = { "DRAWER", "BARREL", "AIMED_DRAWER" })
    void directExtractionNeedsBothDeltasAndARealPlayerSync(Kind kind) {
        request(kind, 2);
        ticks(12);
        assertEquals(1, game.sends);
        game.quantity--;
        game.inventory.set(9, SlotSnapshot.occupied(9, ITEM, 1));
        ticks(2);
        assertEquals(1, game.sends);
        assertEquals(0, plugin.delivered());
        ContainerWindowBridge.afterInventorySlot(new S2FPacketSetSlot(0, 9, null), now);
        tick();
        assertEquals(1, plugin.delivered());
        assertEquals(2, game.sends);
        game.inventory.set(9, SlotSnapshot.occupied(9, ITEM, 2));
        platform.motor.onInventorySlotApplied(0, 9, now);
        ticks(2);
        assertEquals(1, plugin.delivered());
        game.quantity--;
        ticks(2);
        assertEquals(TaskState.SUCCEEDED, state());
        assertEquals(2, plugin.delivered());
        assertEquals(0, game.opens);
    }

    @Test
    void playerCanAuthorizeListAndFillFromAHandheldTerminalWithoutAWorldTarget() {
        game.kind = Kind.HANDHELD;
        LocalStorageCommand commands = StorageWiring.command(platform, game, clock, plugin);
        assertTrue(
            StorageCommandDriver.run(commands, "allow", "held")
                .contains("手持无线终端"));
        target = platform.perception.heldStorageTarget()
            .get();
        game.inventory.set(0, SlotSnapshot.occupied(0, EMPTY, 1));
        platform.perception.ingestVisibleInventory(target, Collections.emptyList(), game.fluids())
            .get();
        assertTrue(
            StorageCommandDriver.run(commands, "list")
                .contains("4000 mB"));
        assertTrue(
            StorageCommandDriver.run(commands, "fill", "1", "1000", "0")
                .contains("1 至 9"));
        assertTrue(
            StorageCommandDriver.run(commands, "fill", "1", "1000", "1")
                .contains("已排队"));
        game.fillHand = true;
        open();
        complete();
        assertTrue(
            StorageCommandDriver.run(commands, "status")
                .contains("1000 mB"));
        assertTrue(
            StorageCommandDriver.run(commands, "revoke", "held")
                .contains("已撤销"));
        assertFalse(
            platform.perception.evaluateSpatialAccess(target, AccessCapability.EXTRACT)
                .allowed());
    }

    @Test
    void coverCommandOnlyAuthorizesTheChosenFace() {
        game.kind = Kind.COVER;
        LocalStorageCommand commands = StorageWiring.command(platform, game, clock, plugin);
        assertTrue(
            StorageCommandDriver.run(commands, "allow", "4")
                .contains("gt_cover_side_4"));
        target = platform.perception.resolveTarget(DIM, CHEST, "gt_cover_side_4")
            .get();
        assertTrue(
            platform.perception.evaluateSpatialAccess(target, AccessCapability.EXTRACT)
                .allowed());
        TargetRef base = platform.perception.resolveTarget(DIM, CHEST, null)
            .get();
        assertFalse(
            platform.perception.evaluateSpatialAccess(base, AccessCapability.EXTRACT)
                .allowed());
        assertTrue(
            StorageCommandDriver.run(commands, "revoke", "4")
                .contains("已撤销"));
        assertFalse(
            platform.perception.evaluateSpatialAccess(target, AccessCapability.EXTRACT)
                .allowed());
    }

    @Test
    void twoDosesWaitForEveryChangedBagSlotAndTheirOwnTankLoss() {
        ContainerInventorySnapshot tank = authorize(Kind.TANK);
        game.shells = 2;
        game.inventory.set(0, SlotSnapshot.occupied(0, EMPTY, 2));
        plugin.fill(new FluidWithdrawalRequest(target, tank.stamp(), WATER, 2000));
        ticks(6);
        assertEquals(1, game.sends);
        game.amount -= 1000;
        game.shells--;
        game.inventory.set(0, SlotSnapshot.occupied(0, EMPTY, 1));
        game.inventory.set(9, SlotSnapshot.occupied(9, FULL, 1));
        platform.motor.onInventorySlotApplied(0, 36, now);
        ticks(2);
        assertEquals(0, plugin.delivered());
        assertEquals(1, game.sends);
        platform.motor.onInventorySlotApplied(0, 9, now);
        ticks(2);
        assertEquals(1000, plugin.delivered());
        assertEquals(2, game.sends);
        game.amount -= 1000;
        game.inventory.set(0, SlotSnapshot.occupied(0, FULL, 1));
        platform.motor.onInventorySlotApplied(0, 36, now);
        ticks(2);
        assertEquals(TaskState.SUCCEEDED, state());
        assertEquals(2000, plugin.delivered());
    }

    @Test
    void wrongFluidVolumeIsNeverConfirmedOrRetried() {
        fill(Kind.TANK);
        ticks(5);
        assertEquals(1, game.sends);
        game.amount -= 750;
        game.inventory.set(0, SlotSnapshot.occupied(0, FULL, 1));
        platform.motor.onInventorySlotApplied(0, 36, now);
        ticks(4);
        assertEquals(TaskState.RECONCILING, state());
        assertEquals(0, plugin.delivered());
        assertEquals(1, game.sends);
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = { "TANK", "FLUID_DRAWER" })
    void fillConfirmsExactlyOneDoseAndOneCarrier(Kind kind) {
        fill(kind);
        ticks(5);
        game.inventory.set(0, SlotSnapshot.occupied(0, FULL, 1));
        platform.motor.onInventorySlotApplied(0, 36, now);
        ticks(2);
        assertEquals(0, plugin.delivered());
        game.amount -= 1000;
        ticks(2);
        assertEquals(TaskState.SUCCEEDED, state());
        assertEquals(1000, plugin.delivered());
        assertEquals(1, game.sends);
    }

    @Test
    void ordinaryDrawerWithdrawalWillNotTopUpExistingHotbarContents() {
        game.inventory.set(4, SlotSnapshot.occupied(4, ITEM, 7));
        request(Kind.DRAWER, 1);
        ticks(12);
        assertEquals(TaskState.FAILED, state());
        assertEquals(0, game.sends);
        assertEquals(SlotSnapshot.occupied(4, ITEM, 7), game.inventory.get(4));
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = { "CHEST", "HANDHELD", "TERMINAL" })
    void itemDeliveriesNeverUseHotbarSpaceOrMergeIntoExistingStacks(Kind kind) {
        game.inventory.set(3, SlotSnapshot.occupied(3, ITEM, 7));
        List<SlotSnapshot> original = new ArrayList<>(game.inventory.subList(0, 9));
        request(kind, 2);
        if (kind == Kind.CHEST) game.slots.set(17, SlotSnapshot.occupied(17, ITEM, 2));
        open();
        complete();
        assertEquals(original, game.inventory.subList(0, 9));
        assertEquals(SlotSnapshot.occupied(9, ITEM, 2), game.inventory.get(9));
    }

    @Test
    void fullMainInventoryWithEmptyHotbarDoesNotInitiatePickup() {
        for (int i = 9; i < 36; i++) game.inventory.set(i, SlotSnapshot.occupied(i, ITEM, 64));
        request(Kind.CHEST, 1);
        game.slots.set(17, SlotSnapshot.occupied(17, ITEM, 1));
        open();
        ticks(3);
        assertEquals(TaskState.FAILED, state());
        assertTrue(game.clicks.isEmpty());
        assertEquals(0, game.sends);
    }

    @Test
    void fullBackpackSyncCanProveDirectDeliveryButNotATruncatedOne() {
        request(Kind.DRAWER, 1);
        ticks(6);
        game.quantity--;
        game.inventory.set(9, SlotSnapshot.occupied(9, ITEM, 1));
        platform.motor.onWindowContentsApplied(0, 44, now);
        ticks(2);
        assertEquals(0, plugin.delivered());
        platform.motor.onWindowContentsApplied(0, 45, now);
        ticks(2);
        assertEquals(1, plugin.delivered());
        assertEquals(1, game.sends);
    }

    @Test
    void switchingHotbarBeforeFillingNeverUsesTheReplacement() {
        fill(Kind.TANK);
        game.selectedSlot = 1;
        ticks(10);
        assertEquals(0, game.sends);
        assertEquals(0, plugin.delivered());
    }

    @Test
    void missingPhysicalDrawerAimStopsBeforeAnyTap() {
        game.hasAim = false;
        request(Kind.AIMED_DRAWER, 1);
        ticks(12);
        assertEquals(0, game.sends);
        assertEquals(0, plugin.delivered());
    }

    @Test
    void refusesFractionalCarrierBeforeAnyAction() {
        ContainerInventorySnapshot snapshot = authorize(Kind.TANK);
        assertThrows(
            IllegalArgumentException.class,
            () -> plugin.fill(new FluidWithdrawalRequest(target, snapshot.stamp(), WATER, 750)));
        ticks(2);
        assertEquals(0, game.sends);
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = { "TERMINAL", "HANDHELD" })
    void terminalHandReceiptsThenBackpackTransactions(Kind kind) {
        request(kind, 16);
        open();
        complete();
        assertEquals(16, game.sends);
        assertEquals(16, plugin.delivered());
        assertEquals(
            16,
            game.inventory.stream()
                .mapToLong(SlotSnapshot::count)
                .sum());
        assertEquals(2, game.clicks.size());
    }

    @Test
    void heldTerminalCannotSurviveDisconnectWithPendingOperation() {
        request(Kind.HANDHELD, 2);
        open();
        tick();
        assertEquals(1, game.sends);
        platform.leave("disconnect");
        platform.join(new WorldKey(WorldKey.Mode.SINGLEPLAYER, "storage", "player"), DIM, "join");
        ContainerWindowBridge.afterNativeHand(now);
        ticks(3);
        assertFalse(
            plugin.latest()
                .isPresent());
        assertTrue(
            platform.perception.knownInventories(DIM)
                .isEmpty());
        assertEquals(1, game.sends);
        assertEquals(0, game.closes);
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = { "HANDHELD", "TERMINAL" })
    void terminalFillsOnlyTheNamedSingleCarrierThenReturnsItToThatSlot(Kind kind) {
        authorize(kind);
        game.inventory.set(0, SlotSnapshot.occupied(0, EMPTY, 1));
        ContainerInventorySnapshot estimate = platform.perception
            .ingestVisibleInventory(target, Collections.emptyList(), game.fluids())
            .get();
        plugin.fill(new FluidWithdrawalRequest(target, estimate.stamp(), WATER, 1000, 0));
        game.fillHand = true;
        open();
        complete();
        assertEquals(1, game.sends);
        assertEquals(1000, plugin.delivered());
        assertEquals(SlotSnapshot.occupied(0, FULL, 1), game.inventory.get(0));
        assertEquals(2, game.clicks.size());
    }

    @Test
    void networkQuantityAloneCannotConfirmAndTimeoutStops() {
        request(Kind.TERMINAL, 3);
        open();
        tick();
        game.quantity -= 3;
        platform.perception.ingestVisibleInventory(target, game.stock(), Collections.emptyList());
        ticks(45);
        assertEquals(0, plugin.delivered());
        assertEquals(1, game.sends);
        assertEquals(TaskState.RECONCILING, state());
    }

    @Test
    void replacingHeldTerminalRevokesAccessAndItsOldDisplay() {
        request(Kind.HANDHELD, 3);
        game.token++;
        tick();
        tick();
        assertFalse(
            platform.perception.latestInventory(target, TelemetrySource.HOLO_CACHE)
                .isPresent());
        assertFalse(
            platform.perception.evaluateSpatialAccess(target, AccessCapability.VIEW)
                .allowed());
        assertTrue(
            platform.perception.knownInventories(DIM)
                .isEmpty());
        assertEquals(0, game.opens);
        assertEquals(0, game.sends);
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = { "COVER", "CHEST", "OUTPUT" })
    void chestCoverAndOutputOnlyTouchTheMappedSource(Kind kind) {
        request(kind, 16);
        game.slots.set(17, SlotSnapshot.occupied(17, ITEM, 64));
        if (kind == Kind.OUTPUT) game.slots.set(2, SlotSnapshot.occupied(2, ITEM, 16));
        open();
        complete();
        assertEquals(16, plugin.delivered());
        assertEquals(
            16,
            game.inventory.stream()
                .mapToLong(SlotSnapshot::count)
                .sum());
        if (kind == Kind.OUTPUT) {
            assertEquals(
                16,
                game.slots.get(2)
                    .count());
            assertEquals(
                48,
                game.slots.get(17)
                    .count()
                    + game.slots.get(4)
                        .count());
        } else assertEquals(
            48,
            game.slots.get(17)
                .count());
    }

    @Test
    void tankWindowWaitsForBothTankAndMappedOutput() {
        fill(Kind.TANK_WINDOW);
        open();
        tick();
        receipt();
        tick();
        receipt();
        ticks(2);
        assertEquals(0, plugin.delivered());
        assertEquals(SlotSnapshot.occupied(4, EMPTY, 1), game.slots.get(4));
        game.slots.set(4, SlotSnapshot.empty(4));
        platform.motor.onInventorySlotApplied(7, 4, now);
        game.slots.set(17, SlotSnapshot.occupied(17, FULL, 1));
        platform.motor.onInventorySlotApplied(7, 17, now);
        ticks(2);
        assertEquals(2, game.clicks.size());
        game.amount -= 1000;
        platform.perception.ingestVisibleInventory(target, Collections.emptyList(), game.fluids());
        complete();
        assertEquals(1000, plugin.delivered());
        assertEquals(SlotSnapshot.occupied(9, FULL, 1), game.inventory.get(9));
    }

    private void receipt() {
        ContainerWindowBridge
            .onConfirmTransaction(new S32PacketConfirmTransaction(game.window, game.transaction, true), now);
    }

    private static final class Game extends SimulatedClient implements WindowTransport, BlockTransferTransport {

        Kind kind;
        boolean hidden;
        long quantity = 64, amount = 4000, token = 1;
        int sends;
        int selectedSlot;
        int shells = 1;
        boolean hasAim = true;

        @Override
        public Optional<Vec3d> aim(TargetRef target, Map<String, String> parameters) {
            return hasAim ? Optional.of(new Vec3d(2, 64.5, 0.5)) : Optional.empty();
        }

        String type = "";
        Function<BlockPos3, Optional<ContainerInventorySnapshot>> sample;

        @Override
        public void bind(Function<BlockPos3, Optional<ContainerInventorySnapshot>> sample,
            Function<TargetRef, Optional<StoragePort>> routes, Function<FluidKey, Optional<CarrierFill>> carriers) {
            this.sample = sample;
        }

        @Override
        public void reset() {}

        @Override
        public Optional<BlockTransferTransport> blockTransfers() {
            return Optional.of(this);
        }

        @Override
        public Optional<WindowTransport> windowTransport() {
            return Optional.of(this);
        }

        @Override
        public boolean supports(String adapter) {
            return true;
        }

        @Override
        public boolean supportsProtocolAdapter(String adapter) {
            return true;
        }

        @Override
        public String refusal(TargetRef target, Map<String, String> params) {
            return null;
        }

        @Override
        public boolean stillCurrent(TargetRef target) {
            return true;
        }

        @Override
        public Optional<BlockPos3> crosshairBlockPosition() {
            return kind == Kind.COVER ? Optional.of(CHEST) : Optional.empty();
        }

        @Override
        public long heldTerminalToken() {
            return kind == Kind.HANDHELD ? token : 0;
        }

        @Override
        public int cursorStackLimit(ItemKey key) {
            return 8;
        }

        @Override
        public Optional<CarrierFill> selectedCarrier(FluidKey fluid) {
            return Optional.of(new CarrierFill(selectedSlot, EMPTY, FULL, fluid, shells, 1000));
        }

        @Override
        public Optional<StoragePort> storagePort(DimensionId dim, BlockPos3 pos, String end) {
            return Optional.of(
                new StoragePort(
                    kind,
                    kind == Kind.COVER || kind == Kind.DRAWER || kind == Kind.AIMED_DRAWER || kind == Kind.FLUID_DRAWER
                        ? BlockFace.WEST
                        : null));
        }

        @Override
        public Optional<PhysicalBlockInfo> inspectBlock(DimensionId dim, BlockPos3 pos) {
            if (!pos.equals(CHEST)) return Optional.empty();
            PhysicalBlockInfo.ContainerCategory category = kind == Kind.CHEST
                ? PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST
                : kind == Kind.TERMINAL ? PhysicalBlockInfo.ContainerCategory.AE2_TERMINAL
                    : PhysicalBlockInfo.ContainerCategory.DIRECT_STORAGE;
            return Optional.of(
                PhysicalBlockInfo.builder(pos)
                    .category(category)
                    .instanceToken(instance)
                    .blockRegistryName("test:source")
                    .build());
        }

        List<SlotSnapshot> stock() {
            return Collections
                .singletonList(quantity == 0 ? SlotSnapshot.empty(0) : SlotSnapshot.occupied(0, ITEM, quantity));
        }

        List<FluidSlotSnapshot> fluids() {
            return Collections.singletonList(FluidSlotSnapshot.occupied(0, WATER, amount, 8000));
        }

        @Override
        public void sampleDirectStorage(WorldPerceptionService service, BlockPos3 pos) {
            service.ingestClientWorldInventory(
                DIM,
                pos,
                null,
                kind == Kind.TANK || kind == Kind.FLUID_DRAWER ? Collections.emptyList() : stock(),
                kind == Kind.TANK || kind == Kind.FLUID_DRAWER ? fluids() : Collections.emptyList());
        }

        @Override
        public Optional<DirectStorageSnapshot> readDirectBlockStorage(BlockPos3 pos) {
            return sample.apply(pos)
                .map(s -> new DirectStorageSnapshot(s.itemSlots(), s.fluidSlots()));
        }

        @Override
        public void sendDirectBlockInteraction(String id, BlockPos3 pos, BlockFace face, Map<String, String> params) {
            sends++;
        }

        @Override
        public String sendCustomProtocolTransfer(String adapter, int id, TargetRef target, Map<String, String> params) {
            assertEquals(fillHand ? "FILL_CARRIER" : "TAKE_SINGLE", params.get("operationDirection"));
            sends++;
            return "await";
        }

        @Override
        public boolean networkWindow() {
            return kind == Kind.HANDHELD || kind == Kind.TERMINAL;
        }

        @Override
        public boolean machineWindow() {
            return kind == Kind.OUTPUT || kind == Kind.TANK_WINDOW || kind == Kind.COVER;
        }

        @Override
        public boolean canTakeOne(ItemKey item) {
            return item.equals(ITEM) && hidden;
        }

        boolean fillHand;

        @Override
        public boolean selectedCarrier(int slot, ItemKey key) {
            return slot == 0 && EMPTY.equals(key);
        }

        @Override
        public boolean canFill(Map<String, String> params) {
            return fillHand && cursor.equals(SlotSnapshot.occupied(0, EMPTY, 1));
        }

        @Override
        public boolean supports(ActionKind kind, TargetRef target, Map<String, String> params) {
            if (kind == ActionKind.OPEN_CONTAINER) {
                type = params.get("expectedContainerType");
                return type != null;
            }
            return hidden;
        }

        @Override
        public boolean observeDisplay(ContainerWindowEvent e) {
            return e.windowId() == 0;
        }

        @Override
        public String currentOpenContainerType() {
            return type;
        }

        @Override
        public Optional<ContainerWindowEvent> identify(int id, int count, long now) {
            return Optional.of(new ContainerWindowEvent(id, type, kind == Kind.HANDHELD ? playerFeet() : CHEST, now));
        }

        @Override
        public boolean matches(int id, TargetRef target) {
            return window == id;
        }

        @Override
        public boolean enterSilentMode(int id, TargetRef target) {
            hidden = true;
            return true;
        }

        @Override
        public void release() {
            hidden = false;
        }

        @Override
        public boolean sending() {
            return false;
        }

        @Override
        public Map<Integer, Integer> backingSlots(int id, TargetRef target) {
            Map<Integer, Integer> map = new HashMap<>();
            map.put(0, 4);
            map.put(1, 17);
            return map;
        }

        @Override
        public short sendWindowClick(int id, int index, int button, int mode) {
            assertTrue(hidden);
            assertEquals(0, mode);
            clicks.add(index);
            boolean toBag = index >= 27;
            List<SlotSnapshot> owner = toBag ? inventory : slots;
            int actual = toBag ? (index - 27 + 9) % 36 : index;
            SlotSnapshot old = owner.get(actual);
            if (cursor.count() == 0) {
                long take = button == 1 ? (old.count() + 1) / 2 : old.count();
                cursor = SlotSnapshot.occupied(
                    0,
                    old.itemKey()
                        .get(),
                    take);
                owner.set(
                    actual,
                    take == old.count() ? SlotSnapshot.empty(actual)
                        : SlotSnapshot.occupied(
                            actual,
                            old.itemKey()
                                .get(),
                            old.count() - take));
            } else {
                long place = button == 1 ? 1 : cursor.count();
                owner.set(
                    actual,
                    SlotSnapshot.occupied(
                        actual,
                        cursor.itemKey()
                            .get(),
                        old.count() + place));
                cursor = place == cursor.count() ? SlotSnapshot.empty(0)
                    : SlotSnapshot.occupied(
                        0,
                        cursor.itemKey()
                            .get(),
                        cursor.count() - place);
            }
            return ++transaction;
        }
    }
}
