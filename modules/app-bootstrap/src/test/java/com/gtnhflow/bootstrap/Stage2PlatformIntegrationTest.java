package com.gtnhflow.bootstrap;

import static com.gtnhflow.bootstrap.SimulatedClient.CHEST;
import static com.gtnhflow.bootstrap.SimulatedClient.ITEM;
import static com.gtnhflow.bootstrap.SimulatedClient.OTHER;
import static com.gtnhflow.bootstrap.Stage1IntegrationTestHarness.OVERWORLD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerChest;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.client.C01PacketChatMessage;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.client.C0EPacketClickWindow;
import net.minecraft.network.play.server.S2DPacketOpenWindow;
import net.minecraft.network.play.server.S2FPacketSetSlot;
import net.minecraft.network.play.server.S30PacketWindowItems;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.input.Keyboard;

import com.google.gson.JsonObject;
import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateCheckContext;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.gate.GateReason;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.DiagnosticsHealthListener;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.mixins.ContainerWindowBridge;
import com.gtnhflow.platform.mixins.MixinHookGateway;
import com.gtnhflow.platform.motor.MotorPlayerController.SimulatedInput;
import com.gtnhflow.platform.motor.adapter.Mc1710MotorPlayerController;
import com.gtnhflow.platform.perception.SpatialAccessPolicy;
import com.gtnhflow.platform.perception.SpatialAccessPolicyCodec;
import com.gtnhflow.platform.perception.SpatialAccessRule;

import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.relauncher.Side;

/** Real bootstrap, G01-G07, perception, motor, hook gateway and asynchronous archives. Only the game is simulated. */
final class Stage2PlatformIntegrationTest {

    private static final WorldKey PROFILE = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "save-1", "player");
    private final Stage1IntegrationTestHarness.MinimalPlugin plugin = new Stage1IntegrationTestHarness.MinimalPlugin(
        WindowTask.PLUGIN);
    private final SimulatedClient game = new SimulatedClient();
    private final Object world = new Object();
    private final Object player = new Object();
    private final List<Object> subscribed = new ArrayList<>();
    private long now = 10_000_000_000L;
    private final ClientPlatform.Clock clock = new ClientPlatform.Clock(() -> now);
    private BlackBoxDiagnosticsSink diagnostics;
    private ClientPlatform platform;
    private ClientSession<Object, Object> session;
    private TaskKernel kernel;

    @BeforeEach
    void setUp(@TempDir Path directory) {
        diagnostics = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(directory),
            new NioDiagnosticsFileSystem(),
            clock,
            DiagnosticsHealthListener.noop());
        platform = new ClientPlatform(clock, game, game, diagnostics);
        session = new ClientSession<>(platform, subscribed::add, subscribed::remove);
        kernel = platform.runtime.taskKernel();
    }

    @AfterEach
    void tearDown() {
        session.disconnect();
        diagnostics.close();
    }

    private ConfigSnapshot accessProfile(AccessCapability... capabilities) {
        EnumSet<AccessCapability> allowed = EnumSet.copyOf(Arrays.asList(capabilities));
        SpatialAccessPolicy policy = new SpatialAccessPolicy(
            Arrays.asList(
                SpatialAccessRule.allowBlock("first", OVERWORLD, CHEST, null, allowed),
                SpatialAccessRule.allowBlock("second", OVERWORLD, OTHER, null, allowed)));
        return new ConfigSnapshot(
            1,
            ConfigScope.WORLD_PROFILE,
            PROFILE,
            SpatialAccessPolicyCodec.CONFIG_NAMESPACE,
            SpatialAccessPolicyCodec.encodeEntries(policy));
    }

    private void observeWithViewAccess() {
        platform.runtime.configService()
            .write(accessProfile(AccessCapability.VIEW));
        session.observe(world, player, 0, () -> PROFILE);
    }

    private void start(AccessCapability... capabilities) {
        if (capabilities.length > 0) {
            platform.runtime.configService()
                .write(accessProfile(capabilities));
        }
        platform.runtime.pluginLifecycleHost()
            .registerPlugin(plugin);
        EnumSet<ActionKind> kinds = EnumSet.of(
            ActionKind.OPEN_CONTAINER,
            ActionKind.CONTAINER_CLICK,
            ActionKind.CLOSE_CONTAINER,
            ActionKind.MOVE_TO_TARGET);
        platform.runtime.actionSupportPolicy()
            .registerPluginWhitelist(
                WindowTask.PLUGIN,
                request -> kinds.contains(request.actionKind()) ? Optional.empty() : Optional.of("UNSUPPORTED"));
        session.observe(world, player, 0, () -> PROFILE);
    }

    private TargetRef target(BlockPos3 position) {
        return platform.perception.resolveTarget(OVERWORLD, position, null)
            .get();
    }

    private void ticks(int count) {
        for (int i = 0; i < count; i++) {
            now += 50_000_000L;
            platform.tick();
        }
    }

    private List<JsonObject> timeline(TaskId task) throws IOException {
        assertTrue(diagnostics.flush(3000));
        Path directory = Paths.get(
            diagnostics.taskArchiveDirectoryPath(task)
                .get());
        return Stage1IntegrationTestHarness.readJsonLines(directory.resolve("timeline.jsonl"));
    }

    private void assertRejected(WindowTask task, String gate, String reason) throws IOException {
        List<JsonObject> rejects = timeline(task.taskId()).stream()
            .filter(
                event -> "GATE_REJECT".equals(
                    event.get("category")
                        .getAsString()))
            .collect(Collectors.toList());
        assertEquals(1, rejects.size(), rejects.toString());
        JsonObject event = rejects.get(0);
        assertEquals(
            gate,
            event.getAsJsonObject("details")
                .get("gateId")
                .getAsString(),
            event.toString());
        assertEquals(
            reason,
            event.get("reasonCode")
                .getAsString(),
            event.toString());
        assertEquals(
            0,
            platform.runtime.resourceLockManager()
                .activeLockCount());
    }

    @Test
    void dedicatedServerPostInitSkipsClientWiring() {
        new GtnhFlowMod().onPostInit(new FMLPostInitializationEvent() {

            @Override
            public Side getSide() {
                return Side.SERVER;
            }
        });
        assertFalse(MixinHookGateway.hasContainerHook());
    }

    @Test
    void zeroPluginsRebindOnceAndLateUnloadCannotTearDownAnotherWorld() throws Exception {
        assertTrue(
            platform.runtime.pluginLifecycleHost()
                .registeredPluginIds()
                .isEmpty());
        session.observe(world, player, 0, () -> PROFILE);
        SessionId initial = platform.perception.currentSessionId();
        assertEquals(
            initial,
            platform.motor.activeSessionId()
                .get());
        assertTrue(MixinHookGateway.hasContainerHook());
        session.observe(world, player, 0, () -> PROFILE);
        assertEquals(initial, platform.perception.currentSessionId());
        Object replacement = new Object();
        session.observe(world, replacement, 0, () -> PROFILE);
        SessionId respawn = platform.perception.currentSessionId();
        assertNotEquals(initial, respawn);
        session.observe(world, replacement, -1, () -> PROFILE);
        SessionId changed = platform.perception.currentSessionId();
        assertNotEquals(respawn, changed);
        assertEquals(
            -1,
            platform.motor.activeDimensionId()
                .get()
                .value());
        Object next = new Object();
        session.observe(next, replacement, -1, () -> PROFILE);
        SessionId joined = platform.perception.currentSessionId();
        assertNotEquals(changed, joined);
        session.unload(world);
        assertEquals(Collections.singletonList(next), subscribed);
        assertEquals(joined, platform.perception.currentSessionId());
        session.unload(next);
        assertTrue(subscribed.isEmpty());
        assertNull(platform.perception.currentSessionId());
        assertFalse(
            platform.motor.activeSessionId()
                .isPresent());
        assertFalse(MixinHookGateway.hasContainerHook());

        session.observe(world, player, 0, () -> PROFILE);
        assertNotEquals(initial, platform.perception.currentSessionId());
        platform.emergencyStop();
        ticks(1);
        assertTrue(kernel.isEmergencyStopped());
        assertTrue(diagnostics.flush(3000));
        assertEquals(
            5,
            Stage1IntegrationTestHarness.listSubdirectories(
                diagnostics.config()
                    .rootDirectory()
                    .resolve("world-sessions"))
                .size());
    }

    @Test
    void manualChestPacketsOnlyProduceWorldObservations() throws IOException {
        observeWithViewAccess();
        Path directory = Paths.get(
            diagnostics.activeLogDirectoryPath()
                .get());
        TargetRef chest = target(CHEST);
        ContainerWindowBridge.onOutgoingPacket(new C01PacketChatMessage("PRIVATE_CHAT_729"), now);
        ContainerWindowBridge.onOutgoingPacket(
            new C08PacketPlayerBlockPlacement(CHEST.x(), CHEST.y(), CHEST.z(), 4, null, 0, 0.5f, 0.5f),
            now);
        // Vanilla displays the GUI before assigning the server ID. Neither callback supplies a verified target.
        ContainerWindowBridge.onScreenChange(null, game.chest, game.chest, null, now);
        game.openChest(7, 3);
        ContainerWindowBridge.onOpenWindow(new S2DPacketOpenWindow(7, 0, "PRIVATE_TITLE_729", 27, true), now);
        ItemStack stack = game.chest.getSlot(3)
            .getStack();
        stack.stackSize = 6;
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("secret", "PRIVATE_NBT_729");
        stack.setTagCompound(tag);
        ContainerWindowBridge.onWindowItems(new S30PacketWindowItems(7, game.chest.getInventory()), now);
        assertUnverified(chest);
        stack.stackSize = 4;
        ContainerWindowBridge.onSetSlot(new S2FPacketSetSlot(7, 3, stack), now);
        ContainerWindowBridge.onOutgoingPacket(new C0EPacketClickWindow(7, 3, 0, 0, stack, (short) 23), now);
        ContainerWindowBridge.onSetSlot(new S2FPacketSetSlot(-1, -1, stack), now);
        assertUnverified(chest);
        receipt((short) 23, true);
        assertUnverified(chest);
        ContainerWindowBridge.onPlayerCloseScreen(game.chest, now);
        ticks(1);
        assertNoAutomaticInteraction();
        session.disconnect();
        assertTrue(diagnostics.flush(3000));

        List<JsonObject> events = observations(directory);
        assertEquals(8, events.size(), events.toString());
        JsonObject use = observation(events.get(0), "C08", "BLOCK_USE_OBSERVED", "0");
        assertFalse(use.has("windowId"));
        assertFields(use, "x", "2", "y", "64", "z", "0", "face", "4");
        JsonObject open = observation(events.get(1), "S2D", "WINDOW_OPEN_OBSERVED", "1");
        assertFields(open, "windowType", "0", "containerSlots", "27");
        JsonObject items = observation(events.get(2), "S30", "WINDOW_ITEMS_OBSERVED", "1");
        assertFields(
            items,
            "slotCount",
            "63",
            "occupiedSlots",
            "1",
            "emptySlots",
            "62",
            "unknownSlots",
            "0",
            "truncated",
            "false");
        assertEquals(
            "6",
            items.get("counts")
                .getAsString()
                .split(",")[3]);
        assertFields(
            observation(events.get(3), "S2F", "SLOT_UPDATE_OBSERVED", "1"),
            "slotIndex",
            "3",
            "count",
            "4",
            "cursor",
            "false");
        assertFields(
            observation(events.get(4), "C0E", "WINDOW_CLICK_OBSERVED", "1"),
            "slotIndex",
            "3",
            "button",
            "0",
            "mode",
            "0",
            "actionNumber",
            "23");
        assertFields(
            observation(events.get(5), "S2F", "SLOT_UPDATE_OBSERVED", "1"),
            "slotIndex",
            "-1",
            "count",
            "4",
            "cursor",
            "true");
        assertFields(
            observation(events.get(6), "S32", "TRANSACTION_OBSERVED", "1"),
            "actionNumber",
            "23",
            "accepted",
            "true",
            "matched",
            "true");
        observation(events.get(7), "CLOSE", "WINDOW_CLOSE_OBSERVED", "1");
        for (int i = 1; i < events.size(); i++) {
            assertFields(
                events.get(i)
                    .getAsJsonObject("details"),
                "windowId",
                i == 5 ? "-1" : "7");
        }

        String report = new String(Files.readAllBytes(directory.resolve("observation.md")), StandardCharsets.UTF_8);
        assertFalse(report.contains("PRIVATE_"));
        assertTrue(report.contains("开窗（S2D）：1 次"), report);
        assertTrue(report.contains("同轮初始同步（S30）：1 次"), report);
        assertTrue(report.contains("光标更新（S2F）：1 次"), report);
        assertTrue(report.contains("同轮匹配且接受（S32）：1 次"), report);
        assertTrue(report.contains("日志缺口：未观察到"), report);
        assertTrue(report.contains("无法确认具体箱子"), report);
    }

    @Test
    void identicalManualChestsReusingWindowIdNeverEstablishOwnership() throws IOException {
        observeWithViewAccess();
        Path directory = Paths.get(
            diagnostics.activeLogDirectoryPath()
                .get());
        ItemStack contents = new ItemStack(new Item(), 6);
        ContainerChest first = displayManualChest(CHEST, contents);
        ContainerWindowBridge.onOutgoingPacket(new C0EPacketClickWindow(7, 3, 0, 0, contents, (short) 23), now);
        assertUnverified(target(CHEST));
        ContainerWindowBridge.onPlayerCloseScreen(first, now);
        ticks(1);
        ContainerChest second = displayManualChest(OTHER, contents);
        ContainerWindowBridge.onConfirmTransaction(new S32PacketConfirmTransaction(7, (short) 23, true), now);
        assertUnverified(target(CHEST));
        assertUnverified(target(OTHER));
        ContainerWindowBridge.onPlayerCloseScreen(second, now);
        assertNoAutomaticInteraction();
        session.disconnect();
        assertTrue(diagnostics.flush(3000));

        List<JsonObject> events = observations(directory);
        assertEquals(10, events.size(), events.toString());
        assertFields(observation(events.get(0), "C08", "BLOCK_USE_OBSERVED", "0"), "x", "2", "z", "0");
        assertFields(observation(events.get(5), "C08", "BLOCK_USE_OBSERVED", "0"), "x", "0", "z", "2");
        assertFields(observation(events.get(1), "S2D", "WINDOW_OPEN_OBSERVED", "1"), "windowId", "7");
        assertFields(observation(events.get(6), "S2D", "WINDOW_OPEN_OBSERVED", "2"), "windowId", "7");
        assertEquals(
            observation(events.get(2), "S30", "WINDOW_ITEMS_OBSERVED", "1").get("counts"),
            observation(events.get(7), "S30", "WINDOW_ITEMS_OBSERVED", "2").get("counts"));
        assertFields(observation(events.get(8), "S32", "TRANSACTION_OBSERVED", "2"), "matched", "false");
    }

    private ContainerChest displayManualChest(BlockPos3 position, ItemStack contents) {
        ContainerWindowBridge.onOutgoingPacket(
            new C08PacketPlayerBlockPlacement(position.x(), position.y(), position.z(), 1, null, 0.5f, 1, 0.5f),
            now);
        InventoryBasic inventory = new InventoryBasic("PRIVATE_TITLE_729", true, 27);
        inventory.setInventorySlotContents(3, contents.copy());
        ContainerChest container = new ContainerChest(game.backpack, inventory);
        ContainerWindowBridge.onScreenChange(null, container, container, null, now);
        container.windowId = 7;
        ContainerWindowBridge.onOpenWindow(new S2DPacketOpenWindow(7, 0, inventory.getInventoryName(), 27, true), now);
        ContainerWindowBridge.onWindowItems(new S30PacketWindowItems(7, container.getInventory()), now);
        assertUnverified(target(position));
        return container;
    }

    @Test
    void worldChangeForgetsPendingManualClickAndDisconnectUnbindsBridge() throws IOException {
        observeWithViewAccess();
        Path first = Paths.get(
            diagnostics.activeLogDirectoryPath()
                .get());
        S2DPacketOpenWindow open = new S2DPacketOpenWindow(7, 0, "PRIVATE_TITLE_729", 27, true);
        C0EPacketClickWindow click = new C0EPacketClickWindow(7, 3, 0, 0, null, (short) 23);
        S32PacketConfirmTransaction late = new S32PacketConfirmTransaction(7, (short) 23, true);
        ContainerWindowBridge.onOpenWindow(open, now);
        ContainerWindowBridge.onOutgoingPacket(click, now);
        session.observe(new Object(), player, 0, () -> PROFILE);
        Path second = Paths.get(
            diagnostics.activeLogDirectoryPath()
                .get());
        assertNotEquals(first, second);
        ContainerWindowBridge.onConfirmTransaction(late, now);
        ContainerWindowBridge.onOpenWindow(open, now);
        ContainerWindowBridge.onConfirmTransaction(late, now);
        session.disconnect();
        assertFalse(MixinHookGateway.hasContainerHook());
        ContainerWindowBridge.onOpenWindow(open, now);
        ContainerWindowBridge.onOutgoingPacket(click, now);
        ContainerWindowBridge.onConfirmTransaction(late, now);
        assertFalse(MixinHookGateway.hasContainerHook());
        assertTrue(diagnostics.flush(3000));
        assertEquals(2, observations(first).size());
        List<JsonObject> events = observations(second);
        assertEquals(3, events.size(), events.toString());
        assertFields(observation(events.get(0), "S32", "TRANSACTION_OBSERVED", "0"), "matched", "false");
        observation(events.get(1), "S2D", "WINDOW_OPEN_OBSERVED", "1");
        assertFields(observation(events.get(2), "S32", "TRANSACTION_OBSERVED", "1"), "matched", "false");
        assertNoAutomaticInteraction();
    }

    private void assertUnverified(TargetRef chest) {
        assertFalse(
            platform.motor.activeContainerSession()
                .isPresent());
        assertFalse(
            platform.perception.latestInventory(chest, TelemetrySource.CONTAINER_SYNC)
                .isPresent());
        assertTrue(
            platform.perception.knownInventories(OVERWORLD)
                .isEmpty());
        assertNoAutomaticInteraction();
    }

    private void assertNoAutomaticInteraction() {
        assertEquals(0, game.opens);
        assertTrue(game.clicks.isEmpty());
        assertEquals(0, game.closes);
        assertTrue(game.inputs.isEmpty());
        assertTrue(
            kernel.activeTasks()
                .isEmpty());
        assertTrue(
            kernel.unresolvedRestrictions()
                .isEmpty());
        assertEquals(
            0,
            platform.runtime.resourceLockManager()
                .activeLockCount());
    }

    private static List<JsonObject> observations(Path directory) throws IOException {
        List<JsonObject> timeline = Stage1IntegrationTestHarness.readJsonLines(directory.resolve("timeline.jsonl"));
        assertFalse(
            timeline.toString()
                .contains("PRIVATE_"));
        for (JsonObject event : timeline) {
            assertFalse(event.has("taskId"), event.toString());
            assertFalse(event.has("actionId"), event.toString());
        }
        return timeline.stream()
            .filter(
                event -> event.has("details") && event.getAsJsonObject("details")
                    .has("packet"))
            .filter(
                event -> "CONTAINER_OP".equals(
                    event.get("category")
                        .getAsString()))
            .collect(Collectors.toList());
    }

    private static JsonObject observation(JsonObject event, String packet, String reason, String round) {
        assertFields(event, "moduleName", "platform-motor", "reasonCode", reason);
        JsonObject details = event.getAsJsonObject("details");
        assertFields(details, "packet", packet, "observationRound", round);
        return details;
    }

    private static void assertFields(JsonObject object, String... pairs) {
        for (int i = 0; i < pairs.length; i += 2) {
            assertTrue(object.has(pairs[i]), pairs[i] + " in " + object);
            assertEquals(
                pairs[i + 1],
                object.get(pairs[i])
                    .getAsString(),
                pairs[i]);
        }
    }

    @Test
    void wrongThreadHookIsRejectedAndReportedThroughWorldArchive() throws Exception {
        session.observe(world, player, 0, () -> PROFILE);
        assertFalse(
            CompletableFuture.supplyAsync(MixinHookGateway::hasContainerHook)
                .get());
        assertTrue(MixinHookGateway.hasContainerHook());
        assertTrue(diagnostics.flush(3000));
        Path directory = Paths.get(
            diagnostics.activeLogDirectoryPath()
                .get());
        assertTrue(
            Stage1IntegrationTestHarness.readJsonLines(directory.resolve("timeline.jsonl"))
                .stream()
                .anyMatch(
                    event -> "MIXIN_WRONG_THREAD".equals(
                        event.get("reasonCode")
                            .getAsString())));
    }

    @Test
    void chunkRefreshInvalidatesOldEvidenceButLightingDoesNot() {
        session.observe(world, player, 0, () -> PROFILE);
        ClientWorldUpdates updates = new ClientWorldUpdates(platform.perception);
        TargetRef original = target(CHEST);
        updates.markBlockForRenderUpdate(CHEST.x(), CHEST.y(), CHEST.z());
        assertEquals(original, target(CHEST));
        updates.markBlockRangeForRenderUpdate(0, 0, 0, 15, 256, 15);
        assertNotEquals(original, target(CHEST));
    }

    @Test
    void g01OldTargetAfterPlayerReplacement() throws Exception {
        start(AccessCapability.OPEN);
        WindowTask stale = new WindowTask("stale", target(CHEST));
        session.observe(world, new Object(), 0, () -> PROFILE);
        kernel.submitTask(stale);
        ticks(1);
        assertRejected(stale, "G01", "SESSION_STALE");
        assertEquals(0, game.opens);
    }

    @Test
    void g02MissingProfileAuthorizationStopsBeforeOpen() throws Exception {
        start();
        game.verifiedWindow = true;
        WindowTask task = new WindowTask("denied", target(CHEST));
        kernel.submitTask(task);
        ticks(2);
        assertRejected(task, "G02", "ACCESS_DENIED");
        assertEquals(0, game.opens);
    }

    @Test
    void pluginCannotGrantItselfSpatialAccessBeforeG02() throws Exception {
        start();
        game.verifiedWindow = true;
        ConfigSnapshot forged = accessProfile(AccessCapability.OPEN, AccessCapability.VIEW);
        SecurityException denied = assertThrows(
            SecurityException.class,
            () -> plugin.context.configService()
                .write(forged));
        assertEquals("CONFIG_SCOPE_DENIED", denied.getMessage());
        session.observe(new Object(), player, 0, () -> PROFILE);
        WindowTask task = new WindowTask("self-grant", target(CHEST));
        plugin.context.taskKernel()
            .submitTask(task);
        ticks(2);
        assertRejected(task, "G02", "ACCESS_DENIED");
        assertEquals(0, game.opens);
    }

    @Test
    void cancelledOpenPassesLateWindowBackToPlayerWithoutBinding() {
        start(AccessCapability.OPEN, AccessCapability.EXTRACT, AccessCapability.VIEW);
        game.verifiedWindow = true;
        WindowTask task = new WindowTask("cancel-open", target(CHEST));
        kernel.submitTask(task);
        ticks(1);
        assertEquals(1, game.opens);
        kernel.cancelTask(task.taskId(), "player cancelled");
        game.openChest(7, 0);
        assertEquals(
            ContainerHookDecision.PASS_THROUGH,
            platform.motor.onWindowOpen(new ContainerWindowEvent(game.window, SimulatedClient.TYPE, CHEST, now)));
        platform.motor.onWindowItemsSynced(game.window, game.slots, game.inventory, game.cursor, now);
        ticks(3);
        assertEquals(TaskState.CANCELLED, state(task));
        assertTrue(task.outcomes.isEmpty());
        assertFalse(
            platform.motor.activeContainerSession()
                .isPresent());
        assertEquals(
            0,
            platform.runtime.resourceLockManager()
                .activeLockCount());
        assertEquals(1, game.opens);
        assertTrue(game.clicks.isEmpty());
        assertEquals(0, game.closes);
    }

    @Test
    void g04ReplacementAfterEnqueueNeverReachesTheController() throws Exception {
        start(AccessCapability.OPEN);
        game.verifiedWindow = true;
        WindowTask task = new WindowTask("replaced", target(CHEST));
        kernel.submitTask(task);
        game.instance++;
        new ClientWorldUpdates(platform.perception).markBlockForUpdate(CHEST.x(), CHEST.y(), CHEST.z());
        ticks(2);
        assertRejected(task, "G04", "TARGET_CHANGED");
        assertEquals(0, game.opens);
    }

    @Test
    void g04InternalReplacementWithoutBlockUpdateStopsBeforeOpen() throws Exception {
        start(AccessCapability.OPEN);
        game.verifiedWindow = true;
        WindowTask task = new WindowTask("silent-replacement", target(CHEST));
        kernel.submitTask(task);
        game.instance++;
        ticks(2);
        assertRejected(task, "G04", "TARGET_CHANGED");
        assertEquals(0, game.opens);
        assertTrue(game.clicks.isEmpty());
    }

    @Test
    void g05ReadOnlyPluginRejectionStopsBeforeTransport() throws Exception {
        start(AccessCapability.OPEN);
        WindowTask task = new WindowTask("filtered", target(CHEST));
        task.checks.add(new GateCheck() {

            @Override
            public String pluginId() {
                return WindowTask.PLUGIN;
            }

            @Override
            public String ruleId() {
                return "disabled";
            }

            @Override
            public GateDecision evaluate(GateCheckContext context) {
                return GateDecision.reject(
                    GateId.G05,
                    Collections.emptyList(),
                    new GateReason(GateId.G05, "window-test.disabled", "已禁用", Collections.emptyMap()));
            }
        });
        kernel.submitTask(task);
        ticks(2);
        assertRejected(task, "G05", "window-test.disabled");
        assertEquals(0, game.opens);
    }

    @Test
    void g06LiveTransportCapabilityDisablesUnverifiableOpen() throws Exception {
        start(AccessCapability.OPEN);
        game.verifiedWindow = new Mc1710MotorPlayerController(stack -> Optional.empty())
            .supportsVerifiedWindowProtocol();
        assertFalse(game.verifiedWindow);
        WindowTask task = new WindowTask("unverified", target(CHEST));
        kernel.submitTask(task);
        ticks(2);
        assertRejected(task, "G06", "UNVERIFIED_PROTOCOL_PATH");
        assertEquals(0, game.opens);
        Container incoming = new Container() {

            @Override
            public boolean canInteractWith(EntityPlayer player) {
                return false;
            }
        };
        ContainerWindowBridge.onScreenChange(null, incoming, null, null, now);
        assertFalse(
            platform.motor.activeContainerSession()
                .isPresent());
    }

    @Test
    void g07ReplacementDuringFeasibilityRecheckNeverReceivesPermit() throws Exception {
        start(AccessCapability.OPEN);
        game.verifiedWindow = true;
        game.replaceDuringPrecheck = true;
        WindowTask task = new WindowTask("last-check", target(CHEST));
        kernel.submitTask(task);
        ticks(2);
        assertRejected(task, "G07", "REQUEST_CHANGED");
        assertEquals(0, game.opens);
    }

    /** Independent simulated server facts. No production path infers any of these from an open request. */
    private WindowTask open(int source, AccessCapability... access) {
        return open(source, false, access);
    }

    private WindowTask open(int source, boolean shift, AccessCapability... access) {
        start(access);
        game.verifiedWindow = true;
        TargetRef chest = target(CHEST);
        WindowTask task = new WindowTask("transfer", chest);
        task.sourceSlot = source;
        task.shift = shift;
        kernel.submitTask(task);
        receiveWindow(task, source);
        syncWindow(
            task,
            chest,
            Arrays.asList(access)
                .contains(AccessCapability.VIEW));
        return task;
    }

    private void receiveWindow(WindowTask task, int source) {
        ticks(1);
        assertEquals(1, game.opens);
        assertEquals(
            1,
            platform.runtime.resourceLockManager()
                .activeLockCount());
        game.openChest(7, Math.max(0, source));
        assertEquals(
            ContainerHookDecision.SUPPRESS_GUI_OPEN,
            platform.motor.onWindowOpen(new ContainerWindowEvent(game.window, SimulatedClient.TYPE, CHEST, now)));
        ticks(1);
        assertTrue(task.outcomes.isEmpty());
        assertTrue(game.clicks.isEmpty());
    }

    private void syncWindow(WindowTask task, TargetRef chest, boolean canView) {
        platform.motor.onWindowItemsSynced(game.window, game.slots, game.inventory, game.cursor, now);
        assertTrue(
            platform.perception.ingestAuthoritativeContainerSync(chest, game.slots, Collections.emptyList())
                .isPresent());
        assertEquals(
            canView,
            plugin.context.worldPerception()
                .latestInventory(chest, TelemetrySource.CONTAINER_SYNC)
                .isPresent());
        assertEquals(
            canView ? 1 : 0,
            plugin.context.worldPerception()
                .knownInventories(OVERWORLD)
                .size());
        ticks(1);
        assertEquals(
            ActionOutcomeState.CONFIRMED,
            task.outcomes.get(0)
                .state());
        assertEquals(
            game.window,
            task.outcomes.get(0)
                .containerSessionId()
                .get()
                .windowId());
    }

    private WindowTask beginPickup() {
        WindowTask task = open(0, AccessCapability.OPEN, AccessCapability.EXTRACT, AccessCapability.VIEW);
        assertEquals(Collections.singletonList(0), game.clicks);
        game.backpack.setItemStack(
            game.chest.getSlot(0)
                .decrStackSize(1));
        game.snapshotChest();
        return task;
    }

    private void receipt(short transaction, boolean accepted) {
        ContainerWindowBridge
            .onConfirmTransaction(new S32PacketConfirmTransaction(game.window, transaction, accepted), now);
    }

    private TaskState state(WindowTask task) {
        return kernel.taskSnapshot(task.taskId())
            .get()
            .state();
    }

    private void assertPickupRestricted(WindowTask task) {
        assertEquals(
            0,
            platform.runtime.resourceLockManager()
                .activeLockCount());
        List<UnresolvedRestriction> restrictions = kernel.unresolvedRestrictions();
        assertEquals(2, restrictions.size());
        assertEquals(
            new HashSet<>(Arrays.asList(target(CHEST).resourceKey(), new ResourceKey("player", OVERWORLD, "cursor"))),
            restrictions.stream()
                .map(UnresolvedRestriction::resourceKey)
                .collect(Collectors.toSet()));
        for (UnresolvedRestriction restriction : restrictions) {
            assertEquals(task.taskId(), restriction.taskId());
            assertEquals(new ActionId("transfer-pickup"), restriction.actionId());
        }
        assertEquals(Collections.singletonList(0), game.clicks);
        assertEquals(0, game.closes);
        assertEquals(SlotSnapshot.occupied(0, ITEM, 1), game.cursor);
    }

    @Test
    void vanillaChestMapsOnlyItsOwnMainInventoryAndHotbar() {
        InventoryPlayer player = new InventoryPlayer(null);
        for (int size : new int[] { 27, 54 }) {
            ContainerChest chest = new ContainerChest(player, new InventoryBasic("test", false, size));
            chest.windowId = 7;
            for (int index = 0; index < 36; index++) {
                int expected = size + (index < 9 ? 27 + index : index - 9);
                assertEquals(expected, Mc1710MotorPlayerController.playerWindowSlot(chest, player, 7, index));
            }
            assertEquals(-1, Mc1710MotorPlayerController.playerWindowSlot(chest, player, 8, 0));
            assertEquals(-1, Mc1710MotorPlayerController.playerWindowSlot(chest, player, 7, -1));
            assertEquals(-1, Mc1710MotorPlayerController.playerWindowSlot(chest, player, 7, 36));
            assertEquals(-1, Mc1710MotorPlayerController.playerWindowSlot(chest, new InventoryPlayer(null), 7, 0));
        }
    }

    @Test
    void extraOffhandAndDuplicateSlotsAreNeverClickTargets() {
        InventoryPlayer player = new InventoryPlayer(null);
        player.mainInventory = new ItemStack[37];
        Container extended = new ContainerChest(player, new InventoryBasic("test", false, 27)) {

            {
                addSlotToContainer(new Slot(player, 36, 0, 0));
                addSlotToContainer(new Slot(player, 0, 0, 0));
            }
        };
        extended.windowId = 7;
        assertEquals(55, Mc1710MotorPlayerController.playerWindowSlot(extended, player, 7, 1));
        assertEquals(-1, Mc1710MotorPlayerController.playerWindowSlot(extended, player, 7, 36));
        assertEquals(-1, Mc1710MotorPlayerController.playerWindowSlot(extended, player, 7, 0));
    }

    @Test
    void temporaryStorageViewOnlyAppliesToSelectedChestUntilRevocationOrSessionChange() {
        session.observe(world, player, 0, () -> PROFILE);
        TargetRef chest = target(CHEST);
        assertFalse(platform.perception.maySampleInventory(OVERWORLD, CHEST, null));
        assertTrue(
            platform.perception.knownInventories(OVERWORLD)
                .isEmpty());
        platform.perception.changeStorageView(chest, true);
        for (AccessCapability capability : AccessCapability.values()) {
            assertEquals(
                capability == AccessCapability.VIEW,
                platform.perception.evaluateSpatialAccess(chest, capability)
                    .allowed());
        }
        assertTrue(platform.perception.maySampleInventory(OVERWORLD, CHEST, null));
        assertFalse(platform.perception.maySampleInventory(OVERWORLD, OTHER, null));
        assertTrue(
            platform.perception
                .ingestHoloInventoryCache(
                    OVERWORLD,
                    CHEST,
                    Collections.singletonList(SlotSnapshot.occupied(0, ITEM, 3)),
                    Collections.emptyList())
                .isPresent());
        assertEquals(
            1,
            platform.perception.knownInventories(OVERWORLD)
                .size());
        assertTrue(
            platform.perception.latestInventory(chest, TelemetrySource.HOLO_CACHE)
                .isPresent());
        platform.perception.changeStorageView(chest, false);
        assertFalse(platform.perception.maySampleInventory(OVERWORLD, CHEST, null));
        assertTrue(
            platform.perception.knownInventories(OVERWORLD)
                .isEmpty());
        assertFalse(
            platform.perception.latestInventory(chest, TelemetrySource.HOLO_CACHE)
                .isPresent());
        platform.perception.changeStorageView(chest, true);
        assertTrue(platform.perception.maySampleInventory(OVERWORLD, CHEST, null));

        session.observe(new Object(), player, 0, () -> PROFILE);
        TargetRef replacement = target(CHEST);
        assertNotEquals(chest.sessionId(), replacement.sessionId());
        assertFalse(
            platform.perception.evaluateSpatialAccess(replacement, AccessCapability.VIEW)
                .allowed());
        assertFalse(platform.perception.maySampleInventory(OVERWORLD, CHEST, null));
        assertTrue(
            platform.perception.knownInventories(OVERWORLD)
                .isEmpty());
        assertEquals(0, game.opens);
        assertTrue(game.clicks.isEmpty());
    }

    @Test
    void withdrawalFromMergedInventoryUsesTheSyncedSlotAndWaitsForTheTransferReceipt() {
        start(AccessCapability.VIEW, AccessCapability.OPEN, AccessCapability.EXTRACT);
        game.verifiedWindow = true;
        TargetRef chest = target(CHEST);
        assertTrue(
            platform.perception
                .ingestHoloInventoryCache(
                    OVERWORLD,
                    CHEST,
                    Collections.singletonList(SlotSnapshot.occupied(0, ITEM, 3)),
                    Collections.emptyList())
                .isPresent());
        ContainerInventorySnapshot display = plugin.context.worldPerception()
            .latestInventory(chest, TelemetrySource.HOLO_CACHE)
            .get();
        assertFalse(display.slotOrderTrusted());
        SlotSnapshot merged = display.itemSlots()
            .get(0);
        assertEquals(3, merged.count());
        StorageWithdrawalRequest request = new StorageWithdrawalRequest(
            display.targetRef(),
            display.stamp(),
            merged.itemKey()
                .get(),
            1);
        ticks(1);
        ContainerInventorySnapshot current = plugin.context.worldPerception()
            .latestInventory(request.targetRef(), TelemetrySource.HOLO_CACHE)
            .get();
        assertTrue(request.matchesSelection(current, clock.monotonicNanos(), WindowTask.MAX_AGE_MS));
        WindowTask task = new WindowTask("storage-transfer", request);
        plugin.context.taskKernel()
            .submitTask(task);
        receiveWindow(task, 17);
        // The display merged two stacks. Real slot zero holds two units and must stay untouched.
        ItemStack pair = game.chest.getSlot(17)
            .getStack()
            .copy();
        pair.stackSize = 2;
        game.chest.getSlot(0)
            .putStack(pair);
        game.snapshotChest();
        syncWindow(task, chest, true);
        assertEquals(Collections.singletonList(17), game.clicks);
        assertEquals(1, task.outcomes.size());
        assertEquals(0, game.closes);
        receipt(game.transaction, true);
        ticks(3);
        assertEquals(TaskState.SUCCEEDED, state(task));
        assertEquals(3, task.outcomes.size());
        assertEquals(
            ActionOutcomeState.CONFIRMED,
            task.outcomes.get(1)
                .state());
        assertEquals(
            1,
            task.outcomes.get(1)
                .verifiedUnits());
        assertEquals(SlotSnapshot.occupied(0, ITEM, 2), game.slots.get(0));
        assertEquals(SlotSnapshot.empty(17), game.slots.get(17));
        assertEquals(SlotSnapshot.occupied(8, ITEM, 1), game.inventory.get(8));
        assertEquals(SlotSnapshot.empty(0), game.cursor);
        assertEquals(Collections.singletonList(17), game.clicks);
        assertEquals(1, game.closes);
    }

    @Test
    void oneShiftTransactionTransfersAWholeStackWithoutTakingPlayerInput() {
        start(AccessCapability.VIEW, AccessCapability.OPEN, AccessCapability.EXTRACT);
        game.verifiedWindow = true;
        TargetRef chest = target(CHEST);
        ContainerInventorySnapshot display = platform.perception
            .ingestHoloInventoryCache(
                OVERWORLD,
                CHEST,
                Collections.singletonList(SlotSnapshot.occupied(0, ITEM, 64)),
                Collections.emptyList())
            .get();
        StorageWithdrawalRequest request = new StorageWithdrawalRequest(chest, display.stamp(), ITEM, 64);
        WindowTask task = new WindowTask("whole-stack", request);
        game.manualInput = true;
        assertFalse(platform.observeKey(Keyboard.KEY_END, true));
        assertFalse(platform.observeKey(Keyboard.KEY_W, true));
        platform.cameraMotion(-37, 11);
        plugin.context.taskKernel()
            .submitTask(task);
        receiveWindow(task, 17);
        game.chest.getSlot(17)
            .getStack().stackSize = 64;
        game.snapshotChest();
        syncWindow(task, chest, true);
        assertEquals(Collections.singletonList(17), game.clicks);
        assertEquals(1, game.transaction);
        assertEquals(SlotSnapshot.empty(17), game.slots.get(17));
        assertEquals(SlotSnapshot.occupied(8, ITEM, 64), game.inventory.get(8));
        assertNull(game.backpack.getItemStack());
        assertEquals(SlotSnapshot.empty(0), game.cursor);

        platform.cameraMotion(3, -48);
        receipt((short) (game.transaction + 1), true);
        ticks(2);
        assertEquals(1, task.outcomes.size());
        assertEquals(0, game.closes);
        receipt(game.transaction, true);
        ticks(3);
        assertEquals(TaskState.SUCCEEDED, state(task));
        assertEquals(
            ActionOutcomeState.CONFIRMED,
            task.outcomes.get(1)
                .state());
        assertEquals(
            64,
            task.outcomes.get(1)
                .verifiedUnits());
        assertEquals(Collections.singletonList(17), game.clicks);
        assertEquals(1, game.closes);
        assertEquals(0, game.simulatedInputCalls);
        assertEquals(0, game.lookCalls);
        assertTrue(game.inputs.isEmpty());
        assertNull(game.backpack.getItemStack());
    }

    @Test
    void unresolvedPickupArchiveStaysProtectedUntilBothResourcesAreReviewed() throws IOException {
        WindowTask task = beginPickup();
        platform.emergencyStop();
        assertPickupRestricted(task);
        assertTrue(diagnostics.flush(3000));
        Path archive = Paths.get(
            diagnostics.taskArchiveDirectoryPath(task.taskId())
                .get());
        assertTrue(kernel.resetEmergencyStop("审核测试"));
        for (int i = 0; i < 22; i++) {
            kernel.submitTask(
                new Stage1IntegrationTestHarness.ScriptedTask(
                    new TaskId("later-" + i),
                    WindowTask.PLUGIN,
                    "test",
                    Collections.emptySet(),
                    view -> Optional.empty()));
            ticks(1);
        }
        assertTrue(diagnostics.flush(5000));
        assertTrue(Files.isDirectory(archive));
        assertTrue(kernel.reconcileAndClearRestriction(target(CHEST).resourceKey(), "已核对来源"));
        assertTrue(diagnostics.flush(3000));
        assertTrue(Files.isDirectory(archive));
        assertTrue(kernel.reconcileAndClearRestriction(new ResourceKey("player", OVERWORLD, "cursor"), "已核对持物"));
        assertTrue(diagnostics.flush(3000));
        assertFalse(Files.exists(archive));
    }

    @Test
    void vanillaShiftTransferNeedsMatchingSimulatedServerReceipt() {
        WindowTask task = open(26, true, AccessCapability.OPEN, AccessCapability.EXTRACT, AccessCapability.VIEW);
        assertEquals(Collections.singletonList(26), game.clicks);
        assertEquals(1, game.transaction);
        assertEquals(SlotSnapshot.empty(26), game.slots.get(26));
        assertEquals(SlotSnapshot.occupied(8, ITEM, 1), game.inventory.get(8));
        assertEquals(SlotSnapshot.empty(0), game.cursor);
        receipt((short) 2, true);
        ticks(2);
        assertEquals(1, task.outcomes.size());
        assertEquals(0, game.closes);
        receipt(game.transaction, true);
        ticks(3);
        assertEquals(TaskState.SUCCEEDED, state(task));
        assertEquals(3, task.outcomes.size());
        assertEquals(
            ActionOutcomeState.CONFIRMED,
            task.outcomes.get(1)
                .state());
        assertEquals(
            1,
            task.outcomes.get(1)
                .verifiedUnits());
        assertEquals(Collections.singletonList(26), game.clicks);
        assertEquals(1, game.closes);
    }

    @Test
    void g02OpenDoesNotAuthorizeViewingOrExtraction() throws Exception {
        WindowTask task = open(0, AccessCapability.OPEN);
        assertRejected(task, "G02", "ACCESS_DENIED");
        assertTrue(game.clicks.isEmpty());
    }

    @Test
    void g06NegativeSlotRejectedWithARealConfirmedWindow() throws Exception {
        WindowTask task = open(-1, AccessCapability.OPEN, AccessCapability.EXTRACT, AccessCapability.VIEW);
        assertRejected(task, "G06", "INVALID_PARAMETERS");
        assertTrue(game.clicks.isEmpty());
        assertEquals(0, game.closes);
        assertTrue(
            kernel.unresolvedRestrictions()
                .isEmpty());
    }

    @Test
    void delayedWrongAndDuplicateReceiptsSettleEachActionOnlyOnce() throws Exception {
        WindowTask task = beginPickup();
        short first = game.transaction;
        receipt((short) (first - 1), true);
        ContainerWindowBridge.onConfirmTransaction(new S32PacketConfirmTransaction(game.window + 1, first, true), now);
        ticks(8);
        assertEquals(1, task.outcomes.size());
        assertEquals(Collections.singletonList(0), game.clicks);
        assertEquals(
            2,
            platform.runtime.resourceLockManager()
                .activeLockCount());

        receipt(first, true);
        receipt(first, true);
        ticks(1);
        assertEquals(Arrays.asList(0, 54), game.clicks);
        assertEquals(
            1,
            task.outcomes.get(1)
                .verifiedUnits());
        assertEquals(
            task.outcomes.get(0)
                .containerSessionId(),
            task.outcomes.get(1)
                .containerSessionId());
        game.chest.getSlot(game.clicks.get(1))
            .putStack(game.backpack.getItemStack());
        game.backpack.setItemStack(null);
        game.snapshotChest();
        receipt(first, true);
        ticks(3);
        assertEquals(0, game.closes);
        assertEquals(2, task.outcomes.size());

        receipt(game.transaction, true);
        receipt(game.transaction, true);
        ticks(3);
        assertEquals(TaskState.SUCCEEDED, state(task));
        assertEquals(4, task.outcomes.size());
        assertTrue(
            task.outcomes.stream()
                .allMatch(o -> o.state() == ActionOutcomeState.CONFIRMED));
        assertEquals(
            1,
            task.outcomes.get(2)
                .verifiedUnits());
        assertFalse(
            task.outcomes.get(3)
                .containerSessionId()
                .isPresent());
        assertEquals(1, game.opens);
        assertEquals(Arrays.asList(0, 54), game.clicks);
        assertEquals(1, game.closes);
        assertFalse(
            platform.motor.activeContainerSession()
                .isPresent());
        assertFalse(
            platform.perception.latestInventory(target(CHEST), TelemetrySource.CONTAINER_SYNC)
                .isPresent());
        assertTrue(
            kernel.unresolvedRestrictions()
                .isEmpty());
        assertEquals(
            0,
            platform.runtime.resourceLockManager()
                .activeLockCount());
        assertEquals(
            4,
            timeline(task.taskId()).stream()
                .filter(
                    event -> "ATOMIC_CONFIRMED".equals(
                        event.get("reasonCode")
                            .getAsString()))
                .count());
    }

    @Test
    void s32ArrivingAfterDeadlineInvalidatesPerceptionImmediately() {
        WindowTask task = beginPickup();
        now += 2_100_000_000L;
        receipt(game.transaction, true);
        assertEquals(TaskState.RECONCILING, state(task));
        assertFalse(
            platform.motor.activeContainerSession()
                .isPresent());
        assertFalse(
            platform.perception.latestInventory(target(CHEST), TelemetrySource.CONTAINER_SYNC)
                .isPresent());
        assertPickupRestricted(task);
    }

    @Test
    void timeoutAndLateReceiptDoNotResubmitOrResolveTheUnknownEffect() {
        WindowTask task = beginPickup();
        ticks(42);
        assertEquals(TaskState.RECONCILING, state(task));
        receipt(game.transaction, true);
        ticks(2);
        assertEquals(TaskState.RECONCILING, state(task));
        assertPickupRestricted(task);
    }

    @Test
    void negativeReceiptWaitsForResyncAndIgnoresContradictoryDuplicate() {
        WindowTask task = beginPickup();
        receipt(game.transaction, false);
        receipt(game.transaction, true);
        ticks(4);
        assertEquals(1, task.outcomes.size());
        assertEquals(Collections.singletonList(0), game.clicks);
        assertTrue(
            kernel.unresolvedRestrictions()
                .isEmpty());
        game.chest.getSlot(0)
            .putStack(game.backpack.getItemStack());
        game.backpack.setItemStack(null);
        game.snapshotChest();
        platform.motor.onWindowItemsSynced(game.window, game.slots, game.inventory, game.cursor, now);
        ticks(2);
        assertEquals(
            ActionOutcomeState.REJECTED,
            task.outcomes.get(1)
                .state());
        assertEquals(TaskState.FAILED, state(task));
        assertTrue(
            kernel.unresolvedRestrictions()
                .isEmpty());
        assertEquals(Collections.singletonList(0), game.clicks);
    }

    @Test
    void emergencyPreservesCursorAndRestrictsChestAndSharedCursor() throws Exception {
        WindowTask task = beginPickup();
        platform.emergencyStop();
        platform.observeKey(Keyboard.KEY_ESCAPE, true);
        platform.observeKey(Keyboard.KEY_ESCAPE, false);
        assertTrue(kernel.isEmergencyStopped());
        assertFalse(
            platform.motor.activeContainerSession()
                .isPresent());
        assertFalse(
            platform.perception.latestInventory(target(CHEST), TelemetrySource.CONTAINER_SYNC)
                .isPresent());
        receipt(game.transaction, true);
        ticks(3);
        assertEquals(TaskState.CANCELLED, state(task));
        assertPickupRestricted(task);

        // These are explicit player actions. Clearing the stop must not clear an unresolved effect.
        game.backpack.setInventorySlotContents(0, game.backpack.getItemStack());
        game.backpack.setItemStack(null);
        game.snapshotChest();
        game.window = 0;
        assertTrue(kernel.resetEmergencyStop("player confirmed"));
        WindowTask blocked = new WindowTask("same", target(CHEST));
        kernel.submitTask(blocked);
        ticks(2);
        assertRejected(blocked, "G03", "UNRESOLVED_EFFECT");
        assertEquals(1, game.opens);
        WindowTask independent = new WindowTask("other", target(OTHER));
        kernel.submitTask(independent);
        ticks(1);
        assertEquals(2, game.opens);
        game.openChest(8, 0);
        assertEquals(
            ContainerHookDecision.SUPPRESS_GUI_OPEN,
            platform.motor.onWindowOpen(new ContainerWindowEvent(game.window, SimulatedClient.TYPE, OTHER, now)));
        platform.motor.onWindowItemsSynced(game.window, game.slots, game.inventory, game.cursor, now);
        assertTrue(
            platform.perception.ingestAuthoritativeContainerSync(target(OTHER), game.slots, Collections.emptyList())
                .isPresent());
        ticks(2);
        assertRejected(independent, "G03", "UNRESOLVED_EFFECT");
        assertEquals(
            2,
            kernel.unresolvedRestrictions()
                .size());
        assertEquals(TaskState.CANCELLED, state(task));
        assertEquals(Collections.singletonList(0), game.clicks);
    }

    @Test
    void escapePausesPendingPickupAndDoesNotReleaseOrReplayOnKeyUp() {
        WindowTask task = beginPickup();
        assertTrue(platform.observeKey(Keyboard.KEY_ESCAPE, true));
        assertFalse(platform.observeKey(Keyboard.KEY_ESCAPE, true));
        ticks(1);
        assertFalse(platform.observeKey(Keyboard.KEY_ESCAPE, false));
        assertFalse(kernel.isEmergencyStopped());
        receipt(game.transaction, true);
        ticks(2);
        assertEquals(TaskState.PAUSED, state(task));
        assertPickupRestricted(task);
        kernel.resumeTask(task.taskId());
        assertEquals(TaskState.PAUSED, state(task));
        assertEquals(1, game.clicks.size());
    }

    private TaskId submitMove() {
        start(AccessCapability.VIEW);
        TargetRef target = target(CHEST);
        TaskId id = new TaskId("lease");
        kernel.submitTask(
            new Stage1IntegrationTestHarness.ScriptedTask(
                id,
                WindowTask.PLUGIN,
                "lease",
                Collections.singleton(target.resourceKey()),
                view -> view.lastOutcome()
                    .isPresent()
                        ? Optional.empty()
                        : Optional.of(
                            Stage1IntegrationTestHarness.request(
                                "continuous",
                                id,
                                view.generation(),
                                "hold",
                                WindowTask.PLUGIN,
                                ActionKind.MOVE_TO_TARGET,
                                target,
                                AccessCapability.VIEW,
                                EvidenceRequirement.NONE,
                                Collections.emptyMap()))));
        return id;
    }

    @Test
    void visibleTargetInReachStillRequiresLeavingTheDoorway() {
        game.doorway = game.playerFeet();
        TaskId id = submitMove();
        // Let the lease turn toward the first safe waypoint without simulating movement.
        for (int i = 0; i < 16 && !game.inputs.contains(SimulatedInput.MOVE_FORWARD); i++) {
            ticks(1);
        }
        assertEquals(
            1,
            platform.runtime.runtimePermitIssuer()
                .activeLeaseCount());
        assertTrue(game.inputs.contains(SimulatedInput.MOVE_FORWARD));
        platform.motor.yieldForPlayerInput();
        ticks(1);
        assertTrue(game.inputs.isEmpty());
        assertEquals(
            TaskState.RUNNING,
            kernel.taskSnapshot(id)
                .get()
                .state());
    }

    @Test
    void cameraAndMovementYieldWithoutLosingTheLeaseOrPausingTheTask() {
        game.playerX = -12.5;
        TaskId moving = submitMove();
        for (int i = 0; i < 16 && !game.inputs.contains(SimulatedInput.MOVE_FORWARD); i++) ticks(1);
        assertTrue(game.inputs.contains(SimulatedInput.MOVE_FORWARD));
        int turns = game.lookCalls;
        for (int i = 0; i < 25; ++i) {
            platform.cameraMotion(2, -3);
            assertTrue(game.inputs.isEmpty());
            ticks(1);
        }
        game.manualInput = true;
        ticks(5);
        game.manualInput = false;
        platform.tick(false);
        assertEquals(turns, game.lookCalls);
        assertTrue(game.inputs.isEmpty());
        assertEquals(
            1,
            platform.runtime.runtimePermitIssuer()
                .activeLeaseCount());
        assertEquals(
            TaskState.RUNNING,
            kernel.taskSnapshot(moving)
                .get()
                .state());
        ticks(1);
        assertTrue(game.inputs.contains(SimulatedInput.MOVE_FORWARD));
        assertEquals(
            TaskGeneration.INITIAL,
            kernel.taskSnapshot(moving)
                .get()
                .generation());
    }

    @Test
    void realLeaseRenewsAcrossTwentyTicksThenReleasesOnEscape() throws Exception {
        game.playerX = -12.5;
        TaskId id = submitMove();
        for (int i = 0; i < 25; i++) {
            ticks(1);
            if (game.inputs.contains(SimulatedInput.MOVE_FORWARD)) {
                game.playerX += 0.2;
            }
        }
        assertEquals(25, clock.clientTick());
        assertEquals(
            1,
            platform.runtime.runtimePermitIssuer()
                .activeLeaseCount());
        assertTrue(game.inputs.contains(SimulatedInput.MOVE_FORWARD));
        assertTrue(game.playerX > -12.5);
        assertTrue(
            timeline(id).stream()
                .anyMatch(
                    event -> "LEASE_RENEWED".equals(
                        event.get("reasonCode")
                            .getAsString())));
        platform.observeKey(Keyboard.KEY_ESCAPE, true);
        assertTrue(game.inputs.isEmpty());
        assertEquals(
            0,
            platform.runtime.runtimePermitIssuer()
                .activeLeaseCount());
        assertEquals(
            0,
            platform.runtime.resourceLockManager()
                .activeLockCount());
        platform.observeKey(Keyboard.KEY_ESCAPE, false);
        ticks(2);
        assertTrue(game.inputs.isEmpty());
        assertEquals(
            TaskState.PAUSED,
            kernel.taskSnapshot(id)
                .get()
                .state());
    }
}
