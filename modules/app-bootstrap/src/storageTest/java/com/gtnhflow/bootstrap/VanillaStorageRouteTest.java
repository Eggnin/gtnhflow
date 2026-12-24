package com.gtnhflow.bootstrap;

import static com.gtnhflow.bootstrap.SimulatedClient.CHEST;
import static com.gtnhflow.bootstrap.SimulatedClient.ITEM;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ICrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.server.S2DPacketOpenWindow;
import net.minecraft.network.play.server.S2FPacketSetSlot;
import net.minecraft.network.play.server.S30PacketWindowItems;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.WindowPresentation;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.feature.storage.StoragePlugin;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.DiagnosticsHealthListener;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.mixins.ContainerWindowBridge;
import com.gtnhflow.platform.motor.MotorWorldTopology;
import com.gtnhflow.platform.motor.container.ChestOpenSequence;
import com.gtnhflow.platform.motor.container.WindowTransport;
import com.gtnhflow.platform.perception.PhysicalBlockInfo;
import com.gtnhflow.platform.ui.adapter.LocalStorageCommand;
import com.gtnhflow.platform.ui.adapter.StorageCommandDriver;

/**
 * Real vanilla ContainerChest, InventoryBasic, initial listener callbacks and quick transfer.
 * Only world state, transport and packet delivery are simulated.
 */
final class VanillaStorageRouteTest {

    private static final DimensionId DIM = new DimensionId(0);
    private long now = 1_000_000_000L;
    @TempDir
    Path dir;
    private Game game;
    private final ClientPlatform.Clock clock = new ClientPlatform.Clock(() -> now);
    private BlackBoxDiagnosticsSink logs;
    private ClientPlatform platform;
    private StoragePlugin plugin;
    private TargetRef target;

    private void start(boolean trapped, boolean paired) {
        game = new Game(trapped, paired);
        logs = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(dir),
            new NioDiagnosticsFileSystem(),
            clock,
            DiagnosticsHealthListener.noop());
        platform = new ClientPlatform(clock, game, game, logs, game);
        plugin = StorageWiring.register(platform);
        platform.join(new WorldKey(WorldKey.Mode.SINGLEPLAYER, "vanilla", "player"), DIM, "world");
        LocalStorageCommand command = StorageWiring.command(platform, game, clock, plugin);
        assertTrue(
            StorageCommandDriver.run(command, "allow")
                .contains("已授权"));
        target = platform.perception.resolveTarget(DIM, CHEST, null)
            .get();
        if (paired) {
            assertFalse(
                platform.perception.evaluateSpatialAccess(target, AccessCapability.EXTRACT)
                    .allowed());
            game.aim = game.partner;
            assertTrue(
                StorageCommandDriver.run(command, "allow")
                    .contains("已授权"));
            game.aim = CHEST;
        }
        platform.perception
            .ingestHoloInventoryCache(
                DIM,
                CHEST,
                Collections.singletonList(SlotSnapshot.occupied(0, ITEM, 1)),
                Collections.emptyList())
            .get();
        assertTrue(
            StorageCommandDriver.run(command, "list")
                .contains("#1"));
        assertTrue(
            StorageCommandDriver.run(command, "take", "1", "1")
                .contains("已排队"));
        for (int i = 0; i < 12 && game.opens == 0; i++) tick(true);
        assertEquals(1, game.opens);
    }

    @AfterEach
    void finish() {
        platform.leave("quit");
        logs.close();
    }

    private void tick(boolean dispatch) {
        now += 50_000_000L;
        platform.tick(dispatch);
    }

    private void open(int id, int type, int size, boolean echo) {
        assertTrue(ContainerWindowBridge.beforeScreenChange(null, game.screen, null, null, now));
        assertTrue(game.staged);
        assertFalse(game.verified);
        assertEquals(0, game.chest.windowId);
        game.openChest(7, game.sourceSlot);
        ContainerWindowBridge.onOpenWindow(new S2DPacketOpenWindow(id, type, "identical", size, false), now);
        game.chest.addCraftingToCrafters(new ICrafting() {

            @Override
            public void sendContainerAndContentsToPlayer(Container c, List contents) {
                ContainerWindowBridge.afterWindowItems(new S30PacketWindowItems(c.windowId, contents), now);
                ContainerWindowBridge.afterSetSlot(new S2FPacketSetSlot(-1, -1, null), now);
            }

            @Override
            public void sendSlotContents(Container c, int slot, ItemStack stack) {
                if (echo) ContainerWindowBridge.afterInventorySlot(new S2FPacketSetSlot(c.windowId, slot, stack), now);
            }

            @Override
            public void sendProgressBarUpdate(Container c, int slot, int value) {}
        });
        assertUntouched();
    }

    private void blocks() {
        platform.motor.onBlockStateApplied(CHEST, game.blockId, 3, now);
        platform.motor.onBlockStateApplied(CHEST.offset(game.side), 0, 0, now);
    }

    private void lid() {
        platform.motor.onBlockActionApplied(CHEST, game.blockId, 1, 1, now);
    }

    private void assertUntouched() {
        assertFalse(game.verified);
        assertTrue(game.clicks.isEmpty());
        assertEquals(0, game.closes);
        assertEquals(0, plugin.delivered());
        assertFalse(
            platform.motor.activeContainerSession()
                .isPresent());
        assertFalse(
            platform.perception.latestInventory(target, TelemetrySource.CONTAINER_SYNC)
                .isPresent());
    }

    @ParameterizedTest
    @ValueSource(strings = { "normal", "trapped", "double", "double-trapped" })
    void sameNameAndAnonymousInventoryWaitForCoordinatesAndLidBeforeClickingTheRealSlot(String variant) {
        start(variant.contains("trapped"), variant.contains("double"));
        open(7, 0, game.slots.size(), true);
        tick(false);
        assertUntouched();
        blocks();
        tick(false);
        assertUntouched();
        lid();
        if (game.partner != null) {
            tick(false);
            assertUntouched();
            platform.motor.onBlockActionApplied(game.partner, game.blockId, 1, 1, now);
        }
        tick(false);
        assertTrue(game.verified);
        assertTrue(game.clicks.isEmpty());
        for (int i = 0; i < 5 && game.clicks.isEmpty(); i++) tick(true);
        assertEquals(Collections.singletonList(game.sourceSlot), game.clicks);
        assertEquals(0, plugin.delivered());
        ContainerWindowBridge.onConfirmTransaction(new S32PacketConfirmTransaction(7, game.transaction, true), now);
        tick(true);
        assertEquals(2, game.clicks.size());
        assertEquals(game.playerWindowSlot(7, 9), game.clicks.get(1));
        assertEquals(0, plugin.delivered());
        ContainerWindowBridge.onConfirmTransaction(new S32PacketConfirmTransaction(7, game.transaction, true), now);
        for (int i = 0; i < 8 && !plugin.latest()
            .get()
            .state()
            .isTerminal(); i++) tick(true);
        assertEquals(
            TaskState.SUCCEEDED,
            plugin.latest()
                .get()
                .state());
        assertEquals(1, plugin.delivered());
        assertEquals(1, game.closes);
        assertEquals(
            1,
            game.inventory.stream()
                .mapToLong(SlotSnapshot::count)
                .sum());
        assertEquals(
            0,
            game.slots.get(game.sourceSlot)
                .count());
    }

    @Test
    void duplicateFirstHalfCannotStandInForTheOtherLid() {
        start(false, true);
        open(7, 0, 54, true);
        blocks();
        lid();
        lid();
        platform.motor.onBlockActionApplied(game.partner, game.blockId, 1, 1, now);
        for (int i = 0; i < 4; i++) tick(true);
        assertUntouched();
    }

    @ParameterizedTest
    @ValueSource(
        strings = { "wrong-id", "wrong-type", "wrong-size", "wrong-chest", "wrong-face", "wrong-kind", "wrong-users",
            "duplicate", "no-echo", "lid-only", "no-lid", "manual-use", "changed-window", "stale", "pause",
            "wrong-order", "closed", "nearby-other", "hotbar-change" })
    void incompleteOrCompetingRepliesNeverAuthorizeClickOrClose(String fault) {
        start(false, false);
        open(
            "wrong-id".equals(fault) ? 8 : 7,
            "wrong-type".equals(fault) ? 1 : 0,
            "wrong-size".equals(fault) ? 54 : 27,
            !"no-echo".equals(fault));
        if ("wrong-order".equals(fault)) lid();
        if ("duplicate".equals(fault)) platform.motor.onWindowContentsApplied(7, 63, now);
        if ("manual-use".equals(fault)) platform.motor.onBlockUseObserved(CHEST, game.side.ordinal(), now);
        if ("changed-window".equals(fault)) game.window = 8;
        if ("closed".equals(fault)) platform.motor.onWindowClosed(7, now);
        if ("nearby-other".equals(fault)) platform.motor.onBlockActionApplied(SimulatedClient.OTHER, 54, 1, 1, now);
        if ("hotbar-change".equals(fault)) {
            game.backpack.setInventorySlotContents(
                1,
                game.chest.getSlot(game.sourceSlot)
                    .getStack()
                    .copy());
            game.snapshotChest();
        }
        if ("pause".equals(fault)) platform.runtime.runtimeTaskKernel()
            .pauseAllByPlayer();
        if (!"lid-only".equals(fault)) {
            platform.motor.onBlockStateApplied(
                "wrong-chest".equals(fault) ? SimulatedClient.OTHER : CHEST,
                "wrong-kind".equals(fault) ? 146 : 54,
                3,
                now);
            platform.motor.onBlockStateApplied("wrong-face".equals(fault) ? CHEST : CHEST.offset(game.side), 0, 0, now);
        }
        if (!"no-lid".equals(fault))
            platform.motor.onBlockActionApplied(CHEST, 54, 1, "wrong-users".equals(fault) ? 2 : 1, now);
        if ("stale".equals(fault)) now += 5_000_000_000L;
        for (int i = 0; i < 48; i++) tick(true);
        assertUntouched();
        assertEquals(1, game.opens);
    }

    @Test
    void expiredOrRevokedOpeningDoesNotSwallowALatePlayerScreen() {
        start(false, false);
        now += 5_000_000_000L;
        assertFalse(ContainerWindowBridge.beforeScreenChange(null, game.screen, null, null, now));
        assertFalse(game.staged);
        assertUntouched();
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void competingUseBeforeTheWindowArrivesLeavesThePlayerInControl(boolean heldItem) {
        start(false, false);
        if (heldItem) ContainerWindowBridge
            .onOutgoingPacket(new C08PacketPlayerBlockPlacement(-1, -1, -1, 255, null, 0, 0, 0), now);
        else platform.motor.onBlockUseObserved(SimulatedClient.OTHER, game.side.ordinal(), now);
        assertFalse(ContainerWindowBridge.beforeScreenChange(null, game.screen, null, null, now));
        assertFalse(game.staged);
        assertUntouched();
    }

    private final class Game extends SimulatedClient implements WindowTransport, WindowPresentation<GuiContainer> {

        private final GuiContainer screen = new GuiContainer(chest) {

            @Override
            protected void drawGuiContainerBackgroundLayer(float partial, int x, int y) {
                fail("the inventory should remain offscreen");
            }
        };
        private boolean staged;

        @Override
        public short sendWindowClick(int id, int index, int button, int mode) {
            assertEquals(0, mode);
            assertEquals(0, button);
            short tx = super.sendWindowClick(id, index, button, mode);
            if (backpack.getItemStack() == null) {
                backpack.setItemStack(
                    chest.getSlot(index)
                        .decrStackSize(1));
            } else {
                chest.getSlot(index)
                    .putStack(backpack.getItemStack());
                backpack.setItemStack(null);
            }
            snapshotChest();
            return tx;
        }

        @Override
        public boolean hold(GuiContainer candidate) {
            staged = candidate == screen && candidate.inventorySlots == chest && !verified;
            return staged;
        }

        @Override
        public GuiContainer inventoryReceiver() {
            return null;
        }

        private BlockFace side;
        private boolean sending, verified;
        private ChestOpenSequence opening;
        private final BlockPos3 partner;
        private final int sourceSlot;
        private final int blockId;
        private BlockPos3 aim = CHEST;

        Game(boolean trapped, boolean paired) {
            super(paired ? 54 : 27);
            partner = paired ? CHEST.offset(BlockFace.SOUTH) : null;
            sourceSlot = paired ? 53 : 17;
            blockId = trapped ? 146 : 54;
        }

        @Override
        public Optional<PhysicalBlockInfo> inspectBlock(DimensionId dimension, BlockPos3 pos) {
            if (!pos.equals(CHEST) && !pos.equals(partner)) return Optional.empty();
            return Optional.of(
                PhysicalBlockInfo.builder(pos)
                    .blockRegistryName(blockId == 54 ? "minecraft:chest" : "minecraft:trapped_chest")
                    .category(
                        blockId == 54 ? PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST
                            : PhysicalBlockInfo.ContainerCategory.TRAPPED_CHEST)
                    .tileTypeId("Chest")
                    .instanceToken(pos.equals(CHEST) ? instance : 2)
                    .build());
        }

        @Override
        public MotorWorldTopology captureTopologySnapshot(BlockPos3 target, int radius) {
            return new OpenRoom(null) {

                @Override
                public ChestKind chestKindAt(int x, int y, int z) {
                    BlockPos3 pos = new BlockPos3(x, y, z);
                    if (!pos.equals(CHEST) && !pos.equals(partner)) return ChestKind.NONE;
                    return blockId == 54 ? ChestKind.NORMAL_CHEST : ChestKind.TRAPPED_CHEST;
                }
            };
        }

        @Override
        public Optional<BlockPos3> crosshairBlockPosition() {
            return Optional.of(aim);
        }

        @Override
        public Optional<WindowTransport> windowTransport() {
            return Optional.of(this);
        }

        @Override
        public boolean supports(ActionKind kind, TargetRef ref, Map<String, String> params) {
            return kind == ActionKind.OPEN_CONTAINER ? "CHEST".equals(params.get("storagePort")) : verified;
        }

        @Override
        public void sendOpenContainerRightClick(BlockPos3 p, BlockFace face, boolean sneak) {
            super.sendOpenContainerRightClick(p, face, sneak);
            side = face;
            opening = new ChestOpenSequence(p, partner, face, blockId, 3);
            sending = true;
            try {
                ContainerWindowBridge.onOutgoingPacket(
                    new C08PacketPlayerBlockPlacement(p.x(), p.y(), p.z(), face.ordinal(), null, 0.5F, 0.5F, 0.5F),
                    now);
            } finally {
                sending = false;
            }
        }

        @Override
        public ChestOpenSequence chestOpening() {
            return opening;
        }

        @Override
        public boolean captureChestWindow(int id) {
            return window == id && chest.windowId == id;
        }

        @Override
        public boolean observeDisplay(ContainerWindowEvent event) {
            return event.windowId() == 0;
        }

        @Override
        public Optional<ContainerWindowEvent> identify(int id, int count, long time) {
            return Optional.of(new ContainerWindowEvent(id, TYPE, opening.returnedPosition(), time));
        }

        @Override
        public boolean matches(int id, TargetRef ref) {
            return window == id && ref.position()
                .equals(opening.returnedPosition());
        }

        @Override
        public boolean enterSilentMode(int id, TargetRef ref) {
            verified = staged && matches(id, ref);
            return verified;
        }

        @Override
        public void release() {
            staged = false;
            verified = false;
            opening = null;
        }

        @Override
        public boolean sending() {
            return sending;
        }
    }
}
