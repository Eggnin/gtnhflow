package com.gtnhflow.bootstrap;

import static com.gtnhflow.bootstrap.SimulatedClient.CHEST;
import static com.gtnhflow.bootstrap.SimulatedClient.ITEM;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;

import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.S2FPacketSetSlot;
import net.minecraft.network.play.server.S30PacketWindowItems;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.input.Keyboard;

import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.feature.storage.StoragePlugin;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.DiagnosticsHealthListener;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.mixins.ContainerWindowBridge;
import com.gtnhflow.platform.motor.MotorPlayerController.SimulatedInput;
import com.gtnhflow.platform.motor.container.WindowTransport;
import com.gtnhflow.platform.perception.PhysicalBlockInfo;
import com.gtnhflow.platform.ui.TerminalDriver;
import com.gtnhflow.platform.ui.adapter.LocalStorageCommand;
import com.gtnhflow.platform.ui.adapter.StorageCommandDriver;

/** Production plugin, gates, window protocol and packet hooks. Simulates the world, controller and server. */
final class StorageRouteTest {

    private static final String TYPE = "cpw.mods.ironchest.ContainerIronChest";
    private static final DimensionId DIM = new DimensionId(0);
    private final LocalClient game = new LocalClient();
    private long now = 20_000_000_000L;
    private final ClientPlatform.Clock clock = new ClientPlatform.Clock(() -> now);
    private BlackBoxDiagnosticsSink diagnostics;
    private ClientPlatform platform;
    private StoragePlugin plugin;
    private TargetRef target;

    @BeforeEach
    void setup(@TempDir Path directory) {
        diagnostics = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(directory),
            new NioDiagnosticsFileSystem(),
            clock,
            DiagnosticsHealthListener.noop());
        platform = new ClientPlatform(clock, game, game, diagnostics);
        plugin = StorageWiring.register(platform);
        platform.join(new WorldKey(WorldKey.Mode.SINGLEPLAYER, "storage-test", "player"), DIM, "join");
        target = platform.perception.resolveTarget(DIM, CHEST, null)
            .get();
    }

    @AfterEach
    void close() {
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

    private void start(int requested) {
        assertTrue(platform.perception.mayGrantLocalWithdrawal(target));
        assertTrue(
            platform.runtime.storageViews()
                .allowWithdrawal(target));
        ContainerInventorySnapshot display = platform.perception
            .ingestHoloInventoryCache(
                DIM,
                CHEST,
                Collections.singletonList(SlotSnapshot.occupied(0, ITEM, 64)),
                Collections.emptyList())
            .get();
        plugin.submit(new StorageWithdrawalRequest(target, display.stamp(), ITEM, requested));
        awaitOpening();
    }

    private void awaitOpening() {
        for (int i = 0; i < 120 && game.opens == 0 && !state().isTerminal(); i++) {
            tick();
            if (game.inputs.contains(SimulatedInput.MOVE_FORWARD)) game.playerX += 0.2;
        }
        assertEquals(
            1,
            game.opens,
            () -> plugin.latest()
                .get()
                .toString());
        assertTrue(game.inputs.isEmpty());
        platform.motor.onWindowOpen(new ContainerWindowEvent(0, TYPE, null, now));
        game.openChest(7, 17);
        game.chest.getSlot(17)
            .getStack().stackSize = 64;
        game.snapshotChest();
    }

    private void contents() {
        ContainerWindowBridge.afterWindowItems(new S30PacketWindowItems(7, game.chest.getInventory()), now);
    }

    private void cursor() {
        ContainerWindowBridge.afterSetSlot(new S2FPacketSetSlot(-1, -1, game.backpack.getItemStack()), now);
    }

    private void receipt(short action, boolean accepted) {
        ContainerWindowBridge.onConfirmTransaction(new S32PacketConfirmTransaction(7, action, accepted), now);
    }

    private void complete() {
        for (int i = 0; i < 100 && !state().isTerminal() && state() != TaskState.RECONCILING; i++) {
            int before = game.clicks.size();
            tick();
            if (game.clicks.size() > before) {
                assertEquals(before + 1, game.clicks.size());
                receipt(game.transaction, true);
            }
        }
        assertEquals(
            TaskState.SUCCEEDED,
            state(),
            () -> plugin.latest()
                .get()
                .toString());
        assertTrue(game.cursor.equals(SlotSnapshot.empty(0)));
        assertEquals(1, game.closes);
        assertEquals(
            0,
            platform.runtime.resourceLockManager()
                .activeLockCount());
        assertTrue(
            platform.runtime.taskKernel()
                .unresolvedRestrictions()
                .isEmpty());
        assertFalse(
            platform.perception.latestInventory(target, TelemetrySource.CONTAINER_SYNC)
                .isPresent());
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 16, 31, 32, 33, 63, 64 })
    void exactAmountWithLiveGatesAndIndependentReceipts(int requested) {
        game.playerX = -12.5;
        start(requested);
        contents();
        tick();
        assertTrue(game.clicks.isEmpty());
        assertFalse(game.hidden);
        cursor();
        assertTrue(game.hidden);
        complete();
        assertEquals(requested, plugin.delivered());
        assertEquals(
            64 - requested,
            game.slots.get(17)
                .count());
        assertEquals(
            requested,
            game.inventory.stream()
                .mapToLong(SlotSnapshot::count)
                .sum());
        assertEquals(
            64 - requested,
            platform.perception.summarizeConservativeStock(DIM, TelemetrySource.HOLO_CACHE, 5000)
                .safeItemCount(ITEM));
    }

    @Test
    void wrongTargetOrIncompleteSyncDoesNotStealThePlayersWindow() {
        start(16);
        game.actual = SimulatedClient.OTHER;
        contents();
        cursor();
        tick();
        assertEquals(TaskState.RECONCILING, state());
        assertFalse(game.hidden);
        assertEquals(0, game.closes);
        assertTrue(game.clicks.isEmpty());
    }

    @Test
    void cursorWithoutFullSyncOrWrongReceiptNeverAdvances() {
        start(16);
        cursor();
        tick();
        assertTrue(game.clicks.isEmpty());
        contents();
        cursor();
        tick();
        receipt((short) (game.transaction + 1), true);
        tick();
        assertEquals(1, game.clicks.size());
        assertEquals(0, plugin.delivered());
        platform.observeKey(Keyboard.KEY_ESCAPE, true);
        receipt(game.transaction, true);
        tick();
        assertEquals(TaskState.PAUSED, state());
        assertEquals(1, game.clicks.size());
        assertEquals(32, game.cursor.count());
        assertFalse(game.hidden);
        assertFalse(
            platform.runtime.taskKernel()
                .unresolvedRestrictions()
                .isEmpty());
        assertEquals(0, game.closes);
    }

    @Test
    void rejectedSplitWaitsForFullResyncAndNeverReplays() {
        start(16);
        contents();
        cursor();
        tick();
        receipt(game.transaction, false);
        game.chest.getSlot(17)
            .getStack().stackSize = 64;
        game.backpack.setItemStack(null);
        game.snapshotChest();
        contents();
        tick();
        assertEquals(1, game.clicks.size());
        cursor();
        tick();
        assertEquals(TaskState.FAILED, state());
        assertEquals(0, plugin.delivered());
        assertEquals(1, game.clicks.size());
        assertFalse(game.hidden);
    }

    @Test
    void viewAloneNeverPermitsWithdrawal() {
        platform.perception.changeStorageView(target, true);
        ContainerInventorySnapshot view = platform.perception
            .ingestHoloInventoryCache(
                DIM,
                CHEST,
                Collections.singletonList(SlotSnapshot.occupied(0, ITEM, 64)),
                Collections.emptyList())
            .get();
        assertThrows(
            IllegalStateException.class,
            () -> plugin.submit(new StorageWithdrawalRequest(target, view.stamp(), ITEM, 16)));
        tick();
        assertEquals(0, game.opens);
    }

    @Test
    void terminalSelectsOneSourceAndQuantityAndRunsThroughTheRealGates() {
        StorageWiring.command(platform, game, clock, plugin);
        try (TerminalDriver ui = new TerminalDriver(platform.ui, platform.controls(null))) {
            assertTrue(ui.shows("暂无库存"));
            ui.click("设备");
            ui.click("连接仓储");
            ui.pick();
            assertFalse(
                platform.runtime.storageViews()
                    .withdrawalAllowed(target));
            ui.click("确认授权");
            assertTrue(
                platform.runtime.storageViews()
                    .withdrawalAllowed(target));
            ui.click("返回");
            platform.perception
                .ingestHoloInventoryCache(
                    DIM,
                    CHEST,
                    Collections.singletonList(SlotSnapshot.occupied(0, ITEM, 64)),
                    Collections.emptyList())
                .get();
            ui.click("仓库");
            ui.click(ITEM.toString());
            ui.amount("16");
            ui.doubleClick("取出");
            assertTrue(ui.shows("本次  16 个"));
            assertFalse(
                plugin.latest()
                    .isPresent());
            ui.click("修改");
            ui.click("取出");
            assertTrue(ui.shows("本次  16 个"));
            ui.click("确认取出");
            platform.tick(false);
            assertEquals(TaskState.QUEUED, state());
            assertEquals(0, game.opens);
            ui.click("任务");
            ui.click("全部暂停");
            assertEquals(TaskState.PAUSED, state());
            ui.click("恢复任务");
            assertEquals(TaskState.RUNNING, state());
        }
        awaitOpening();
        contents();
        tick();
        cursor();
        complete();
        assertEquals(16, plugin.delivered());
        assertEquals(
            48,
            game.slots.get(17)
                .count());
    }

    @Test
    void playerCommandsRequireAnExplicitGrantAndFreshListedChoice() {
        LocalStorageCommand commands = StorageWiring.command(platform, game, clock, plugin);
        assertTrue(
            StorageCommandDriver.run(commands, "allow")
                .contains("本次允许"));
        platform.perception.ingestClientWorldInventory(
            DIM,
            CHEST,
            null,
            Collections.singletonList(SlotSnapshot.occupied(0, ITEM, 64)),
            Collections.emptyList());
        assertTrue(
            StorageCommandDriver.run(commands, "list")
                .contains("#1"));
        assertTrue(
            StorageCommandDriver.run(commands, "take", "1", "65")
                .contains("库存范围"));
        assertTrue(
            StorageCommandDriver.run(commands, "list")
                .contains("#2"));
        assertTrue(
            StorageCommandDriver.run(commands, "take", "1", "16")
                .contains("失效"));
        assertFalse(
            plugin.latest()
                .isPresent());
        assertTrue(
            StorageCommandDriver.run(commands, "take", "2", "16")
                .contains("已排队"));
        assertTrue(
            StorageCommandDriver.run(commands, "take", "2", "16")
                .contains("失效"));
        platform.observeKey(Keyboard.KEY_ESCAPE, true);
        assertTrue(
            StorageCommandDriver.run(commands, "status")
                .contains("暂停"));
        platform.observeKey(Keyboard.KEY_ESCAPE, false);
        StorageCommandDriver.run(commands, "resume");
        assertEquals(TaskState.RUNNING, state());
        StorageCommandDriver.run(commands, "revoke");
        tick();
        tick();
        assertTrue(state().isTerminal());
        assertEquals(0, game.opens);
        assertTrue(
            platform.perception.knownInventories(DIM)
                .isEmpty());
    }

    @Test
    void twoStacksInTheSameChestCanMeetOneRequest() {
        start(40);
        ItemStack first = game.chest.getSlot(17)
            .getStack();
        first.stackSize = 32;
        game.chest.getSlot(2)
            .putStack(first.copy());
        game.snapshotChest();
        contents();
        cursor();
        complete();
        assertEquals(40, plugin.delivered());
        assertEquals(
            40,
            game.inventory.stream()
                .mapToLong(SlotSnapshot::count)
                .sum());
        assertEquals(
            24,
            game.slots.stream()
                .mapToLong(SlotSnapshot::count)
                .sum());
    }

    @Test
    void incompleteBaselineDoesNotBecomeClickable() {
        start(16);
        ContainerWindowBridge.afterWindowItems(new S30PacketWindowItems(7, Collections.emptyList()), now);
        cursor();
        tick();
        assertEquals(TaskState.RECONCILING, state());
        assertFalse(game.hidden);
        assertTrue(game.clicks.isEmpty());
    }

    @Test
    void competingManualClickBeforeBaselinePreventsAnyAutomaticClick() {
        start(16);
        contents();
        platform.motor.onWindowClickObserved(7, 4, 0, 0, (short) 1, now);
        cursor();
        tick();
        assertFalse(game.hidden);
        assertEquals(TaskState.RECONCILING, state());
        assertTrue(game.clicks.isEmpty());
        assertEquals(0, game.closes);
    }

    @Test
    void unexpectedFullSyncWhileHoldingCannotChangeTheReturnBaseline() {
        start(16);
        contents();
        cursor();
        tick();
        receipt(game.transaction, true);
        game.chest.getSlot(17)
            .getStack().stackSize++;
        game.snapshotChest();
        contents();
        cursor();
        tick();
        tick();
        assertEquals(1, game.clicks.size());
        assertEquals(32, game.cursor.count());
        assertFalse(game.hidden);
        assertEquals(0, game.closes);
    }

    @Test
    void changedSourceAfterPickupCannotReceiveAnAutomaticReturn() {
        start(16);
        contents();
        cursor();
        tick();
        receipt(game.transaction, true);
        game.chest.getSlot(17)
            .getStack().stackSize++;
        game.snapshotChest();
        tick();
        tick();
        assertTrue(state().isTerminal());
        assertEquals(1, game.clicks.size());
        assertEquals(32, game.cursor.count());
        assertEquals(0, plugin.delivered());
        assertEquals(0, game.closes);
        assertFalse(game.hidden);
    }

    @Test
    void revokeWhileMovingBlocksTheOpening() {
        game.playerX = -12.5;
        assertTrue(
            platform.runtime.storageViews()
                .allowWithdrawal(target));
        ContainerInventorySnapshot display = platform.perception
            .ingestHoloInventoryCache(
                DIM,
                CHEST,
                Collections.singletonList(SlotSnapshot.occupied(0, ITEM, 64)),
                Collections.emptyList())
            .get();
        plugin.submit(new StorageWithdrawalRequest(target, display.stamp(), ITEM, 16));
        tick();
        platform.runtime.storageViews()
            .change(target, false);
        for (int i = 0; i < 50 && !state().isTerminal(); i++) tick();
        assertTrue(state().isTerminal());
        assertEquals(0, game.opens);
        assertTrue(game.inputs.isEmpty());
    }

    private static final class LocalClient extends SimulatedClient implements WindowTransport {

        boolean hidden;
        BlockPos3 actual = CHEST;

        @Override
        public Optional<BlockPos3> crosshairBlockPosition() {
            return Optional.of(CHEST);
        }

        @Override
        public boolean isAdapterAvailable(String id) {
            return "iron_chest_window".equals(id);
        }

        @Override
        public Optional<PhysicalBlockInfo> inspectBlock(DimensionId dim, BlockPos3 pos) {
            return CHEST.equals(pos) ? Optional.of(
                PhysicalBlockInfo.builder(pos)
                    .instanceToken(instance)
                    .category(PhysicalBlockInfo.ContainerCategory.LOCAL_CHEST)
                    .blockRegistryName("test:local")
                    .build())
                : Optional.empty();
        }

        @Override
        public Optional<WindowTransport> windowTransport() {
            return Optional.of(this);
        }

        @Override
        public boolean supports(ActionKind kind, TargetRef ref, Map<String, String> params) {
            return kind == ActionKind.OPEN_CONTAINER ? StorageRouteTest.TYPE.equals(params.get("expectedContainerType"))
                : hidden;
        }

        @Override
        public String currentOpenContainerType() {
            return window == 0 ? "" : StorageRouteTest.TYPE;
        }

        @Override
        public boolean observeDisplay(ContainerWindowEvent e) {
            return e.windowId() == 0;
        }

        @Override
        public Optional<ContainerWindowEvent> identify(int id, int count, long now) {
            return Optional.of(new ContainerWindowEvent(id, StorageRouteTest.TYPE, actual, now));
        }

        @Override
        public boolean matches(int id, TargetRef ref) {
            return window == id && ref.position()
                .equals(actual);
        }

        @Override
        public boolean enterSilentMode(int id, TargetRef ref) {
            hidden = matches(id, ref);
            return hidden;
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
        public short sendWindowClick(int id, int index, int button, int mode) {
            assertTrue(hidden);
            short tx = super.sendWindowClick(id, index, button, mode);
            if (mode == 0) {
                Slot slot = chest.getSlot(index);
                ItemStack held = backpack.getItemStack();
                if (held == null) {
                    int n = slot.getStack().stackSize;
                    backpack.setItemStack(slot.decrStackSize(button == 1 ? (n + 1) / 2 : n));
                } else if (button == 1) {
                    if (slot.getStack() == null) slot.putStack(held.splitStack(1));
                    else {
                        slot.getStack().stackSize++;
                        held.stackSize--;
                    }
                } else {
                    assertNull(slot.getStack());
                    slot.putStack(held);
                    backpack.setItemStack(null);
                }
                snapshotChest();
            }
            return tx;
        }
    }
}
