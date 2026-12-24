package com.gtnhflow.bootstrap;

import static java.util.Collections.emptyList;
import static java.util.Collections.emptyMap;
import static java.util.Collections.emptySet;
import static java.util.Collections.singleton;
import static java.util.Collections.singletonList;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.HotbarState;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.feature.crafting.CraftingPlugin;
import com.gtnhflow.feature.crafting.adapter.SingleMachineProtocol;
import com.gtnhflow.feature.crafting.core.executor.MachineOrderPlan;
import com.gtnhflow.feature.crafting.core.executor.MachineOrderProgress;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding;
import com.gtnhflow.feature.crafting.core.multiblock.MachineCatalog;
import com.gtnhflow.feature.crafting.core.planner.CraftingPlanner;
import com.gtnhflow.feature.crafting.core.planner.Material;
import com.gtnhflow.feature.crafting.core.planner.Recipe;
import com.gtnhflow.feature.crafting.core.planner.RoutePolicy;
import com.gtnhflow.feature.crafting.core.singleblock.SolidSlots;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.DiagnosticsHealthListener;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.motor.PlatformMotorService;
import com.gtnhflow.platform.motor.container.BlockTransferTransport;
import com.gtnhflow.platform.motor.container.WindowLayout;
import com.gtnhflow.platform.motor.container.WindowTransport;
import com.gtnhflow.platform.perception.PhysicalBlockInfo;
import com.gtnhflow.platform.perception.SpatialAccessPolicy;
import com.gtnhflow.platform.perception.SpatialAccessRule;
import com.gtnhflow.platform.perception.WorldPerceptionService;
import com.gtnhflow.platform.runtime.PlatformRuntime;
import com.gtnhflow.platform.ui.TerminalDriver;
import com.gtnhflow.platform.ui.adapter.LocalWindowCommand;
import com.gtnhflow.platform.ui.adapter.WindowCommandDriver;

/** Actual runtime, WAILA parser, motor protocol evaluation and task. Server and physical transport are simulated. */
final class SingleMachineFlowTest {

    private static final BlockPos3 POS = SimulatedClient.CHEST;
    private static final BlockPos3 NEXT = SimulatedClient.OTHER;
    private static final DimensionId DIM = new DimensionId(0);
    private static final String TYPE = SingleMachineProtocol.open()
        .get("expectedContainerType");
    private static final ItemKey RAW = new ItemKey("test:iron", 2);
    private static final ItemKey PRODUCT = new ItemKey("test:plate", 4);
    private static final ItemKey FINAL = new ItemKey("test:wire", 0);
    private static final SlotSnapshot APPROVED = SlotSnapshot.occupied(14, RAW, 2);
    private final MachineClient client = new MachineClient();
    private long now = 10_000_000_000L;
    private final ClientPlatform.Clock clock = new ClientPlatform.Clock(() -> now);
    private final RoutePolicy preferences = new RoutePolicy(
        emptyList(),
        emptySet(),
        emptyMap(),
        emptySet(),
        emptyMap(),
        emptyMap());
    private PlatformRuntime runtime;
    private PlatformMotorService motor;
    private WorldPerceptionService world;
    private CraftingPlugin plugin;
    private BlackBoxDiagnosticsSink diagnostics;
    private LocalWindowCommand command;
    private ClientPlatform platform;
    private TaskId task;
    private boolean extended = true;

    @BeforeEach
    void setup(@TempDir Path logs) {
        diagnostics = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(logs),
            new NioDiagnosticsFileSystem(),
            clock,
            DiagnosticsHealthListener.noop());
        platform = new ClientPlatform(clock, client, client, diagnostics);
        world = platform.perception;
        motor = platform.motor;
        runtime = platform.runtime;
        WorldKey profile = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "test", "owner");
        platform.join(profile, DIM, "join");
        world.setSpatialAccessPolicy(
            new SpatialAccessPolicy(
                Arrays.asList(
                    SpatialAccessRule.allowBlock("bench", DIM, POS, null, EnumSet.allOf(AccessCapability.class)),
                    SpatialAccessRule
                        .allowBlock("secondary", DIM, NEXT, null, EnumSet.allOf(AccessCapability.class)))));
        now += 3_000_000_000L;
        tick();
        telemetry(false, true);
        Recipe.Requirement capacity = new Recipe.Requirement("press", 32, 0, false);
        Recipe recipe = Recipe.machine(
            "plate",
            Material.item(PRODUCT),
            1,
            singletonList(Recipe.Input.consume(Material.item(RAW), 2)),
            capacity,
            20,
            false,
            true);
        Recipe.Requirement second = new Recipe.Requirement("mill", 32, 0, false);
        Recipe wire = Recipe.machine(
            "wire",
            Material.item(FINAL),
            2,
            singletonList(Recipe.Input.consume(Material.item(PRODUCT), 1)),
            second,
            10,
            false,
            true);
        Recipe bulkWire = Recipe.machine(
            "faster-bulk-wire",
            Material.item(FINAL),
            4,
            singletonList(Recipe.Input.consume(Material.item(PRODUCT), 2)),
            second,
            1,
            false,
            true);
        plugin = new CraftingPlugin(
            new CraftingPlanner(Arrays.asList(recipe, bulkWire, wire)),
            2000,
            () -> profile,
            (model,
                observation) -> model == 27 || model == 28 ? Optional.of(
                    new MachineCatalog.Model(
                        MachineBinding.Role.SINGLE,
                        model == 27 ? capacity : second,
                        0,
                        0,
                        new SolidSlots(5, 1, 6, 3, 4)))
                    : Optional.empty());
        command = CraftingWiring.command(platform, client, client::readPlayerInventorySlots, clock, plugin);
        plugin.bindMachine(
            world.resolveTarget(DIM, POS, null)
                .get(),
            emptyMap(),
            now);
    }

    @AfterEach
    void close() {
        platform.leave("done");
        diagnostics.close();
    }

    private TaskSnapshot state() {
        return runtime.taskKernel()
            .taskSnapshot(task)
            .get();
    }

    private void telemetry(boolean active, boolean enabled) {
        telemetry(POS, active, enabled);
    }

    private void telemetry(BlockPos3 pos, boolean active, boolean enabled) {
        now += 1_000_000L;
        Map<String, String> fields = new HashMap<>();
        fields.put("isActiveSingleBlock", Boolean.toString(active));
        fields.put("isAllowedToWorkSingleBlock", Boolean.toString(enabled));
        if (extended) {
            fields.put("mWorks", enabled ? "0" : "1");
            fields.put("mActive", active ? "1" : "0");
            fields.put("mID", pos.equals(POS) ? "27" : "28");
            fields.put("mProgresstime", active ? "3" : "0");
            fields.put("mStoredSteam", "0");
            fields.put("mStoredEnergy", "1024");
            fields.put("Eu", "1024");
        }
        fields.put("progressSingleBlock", active ? "3" : "0");
        fields.put("maxProgressSingleBlock", "20");
        fields.put("stutteringSingleBlock", "false");
        fields.put("blockedSteamVentSingleBlock", "false");
        world
            .onTelemetryPacketReceived(new TelemetryPacketPayload(pos.x(), pos.y(), pos.z(), "test:tile", fields, now));
    }

    private void tick() {
        now += 50_000_000L;
        platform.tick();
    }

    private String command(String... args) {
        return WindowCommandDriver.run(command, args);
    }

    private void baseInventory() {
        world.setSpatialAccessPolicy(SpatialAccessPolicy.empty());
        client.selected = 0;
        client.inventory.set(14, SlotSnapshot.empty(14));
        client.inventory.set(7, SlotSnapshot.occupied(7, new ItemKey("test:tool", 3), 1));
        client.inventory.set(2, SlotSnapshot.occupied(2, new ItemKey("test:terminal", 0), 1));
        assertTrue(command("bind").contains("已绑定"));
    }

    private void drawer(StoragePort.Kind kind) {
        baseInventory();
        client.drawer = kind;
        client.aim = NEXT;
        String grant = command("source");
        assertTrue(grant.contains("已授权"), grant);
        world.sampleDirectStorage(NEXT);
        client.aim = POS;
    }

    private void wireless() {
        baseInventory();
        client.token = 42;
        client.selected = 2;
        String grant = command("source", "held");
        assertTrue(grant.contains("已授权"), grant);
        world.ingestVisibleInventory(
            world.heldStorageTarget()
                .get(),
            client.stock(),
            emptyList())
            .get();
    }

    private void beginAuto(String expected) {
        String plan = command("auto", "test:plate@4", "1");
        assertTrue(plan.contains(expected), plan);
        String start = command("start");
        assertTrue(start.contains("已排队"), start);
        task = plugin.latestOrder()
            .get().task.taskId();
    }

    private void waitFor(java.util.function.BooleanSupplier condition) {
        for (int n = 0; n < 50 && !condition.getAsBoolean()
            && !state().state()
                .isTerminal(); n++) {
            telemetry(false, true);
            tick();
        }
        assertTrue(condition.getAsBoolean(), () -> state().toString() + " " + command("status") + " " + client.sent);
    }

    private void drawerGain(int slot) {
        client.quantity--;
        client.inventory.set(
            slot,
            SlotSnapshot.occupied(
                slot,
                RAW,
                client.inventory.get(slot)
                    .count() + 1));
        motor.onInventorySlotApplied(0, slot < 9 ? slot + 36 : slot, now);
        tick();
    }

    private void finishPreparedStack(int origin) {
        waitFor(() -> client.opens == 1);
        client.arranging = true;
        arrive(POS);
        assertEquals(client.playerWindowSlot(9, origin), client.sent.get(0));
        reply(0);
        tick();
        client.arranging = false;
        reply(1);
        tick();
        batch(POS, 9, PRODUCT, 1);
        tick();
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state(), () -> state().toString());
        assertEquals(SlotSnapshot.occupied(9, PRODUCT, 1), client.inventory.get(9));
    }

    @Test
    void nonIronHotbarIngredientUsesOnlyExactMetaAndLeavesSurplusInPlace() {
        baseInventory();
        client.aim = NEXT;
        telemetry(NEXT, false, true);
        assertTrue(command("bind").contains("已绑定"));
        client.inventory.set(1, SlotSnapshot.occupied(1, new ItemKey("test:plate", 2), 12));
        client.inventory.set(4, SlotSnapshot.occupied(4, PRODUCT, 5));
        List<SlotSnapshot> original = new ArrayList<>(client.inventory.subList(0, 9));
        String plan = command("auto", "test:wire@0", "2");
        assertTrue(plan.contains("第 5 格 test:plate@4 × 2"), plan);
        assertTrue(command("start").contains("已排队"));
        task = plugin.latestOrder()
            .get().task.taskId();
        client.arranging = true;
        tick();
        arrive(NEXT);
        for (int i = 0; i < 4; i++) {
            reply(i);
            if (i == 3) client.arranging = false;
            tick();
        }
        batch(NEXT, 9, FINAL, 4);
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state());
        original.set(4, SlotSnapshot.occupied(4, PRODUCT, 3));
        assertEquals(original, client.inventory.subList(0, 9));
        assertEquals(SlotSnapshot.occupied(9, FINAL, 4), client.inventory.get(9));
    }

    @Test
    void directOrderDoesNotReplaceAnEmptiedHotbarIngredientWithTheOutput() {
        baseInventory();
        client.inventory.set(4, SlotSnapshot.occupied(4, RAW, 2));
        List<SlotSnapshot> original = new ArrayList<>(client.inventory.subList(0, 9));
        assertTrue(command("plan", "5").contains("test:plate"));
        assertTrue(command("start").contains("已排队"));
        task = plugin.latestOrder()
            .get().task.taskId();
        tick();
        arrive(POS);
        int destination = batch(POS, 4, PRODUCT, 1);
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state());
        assertTrue(destination >= 9);
        original.set(4, SlotSnapshot.empty(4));
        assertEquals(original, client.inventory.subList(0, 9));
    }

    @Test
    void unselectedMatchingHotbarStackBlocksNativeMergeBeforeTheFirstTap() {
        drawer(StoragePort.Kind.DRAWER);
        client.inventory.set(4, SlotSnapshot.occupied(4, RAW, 5));
        client.inventory.set(13, SlotSnapshot.occupied(13, RAW, 1));
        String preview = command("auto", "test:plate@4", "1", "14");
        assertTrue(preview.contains("抽屉"), preview);
        assertTrue(command("start").contains("已排队"));
        task = plugin.latestOrder()
            .get().task.taskId();
        waitFor(
            () -> state().state()
                .isTerminal());
        assertEquals(0, client.directlySent);
        assertEquals(SlotSnapshot.occupied(4, RAW, 5), client.inventory.get(4));
    }

    @Test
    void drawerUsesActualNewHotbarStackAndKeepsExistingOrder() {
        drawer(StoragePort.Kind.DRAWER);
        List<SlotSnapshot> original = new ArrayList<>(client.inventory.subList(0, 9));
        beginAuto("抽屉");
        waitFor(() -> client.directlySent == 1);
        drawerGain(0);
        waitFor(() -> client.directlySent == 2);
        drawerGain(0);
        finishPreparedStack(0);
        assertEquals(original, client.inventory.subList(0, 9));
        assertEquals(Arrays.asList(1, 0), client.switches);
        assertEquals(2, client.directlySent);
    }

    @Test
    void aimedDrawerMayTopUpOnlySelectedMaterialInHotbar() {
        drawer(StoragePort.Kind.AIMED_DRAWER);
        client.inventory.set(4, SlotSnapshot.occupied(4, RAW, 1));
        List<SlotSnapshot> original = new ArrayList<>(client.inventory.subList(0, 9));
        beginAuto("取 test:iron@2 × 1");
        waitFor(() -> client.directlySent == 1);
        drawerGain(4);
        finishPreparedStack(4);
        original.set(4, SlotSnapshot.empty(4));
        assertEquals(original, client.inventory.subList(0, 9));
        assertEquals(1, client.directlySent);
        assertTrue(client.switches.isEmpty());
    }

    @Test
    void drawerCanDeliverToTwoDifferentPlayerSlotsBeforeRebalancing() {
        drawer(StoragePort.Kind.DRAWER);
        List<SlotSnapshot> bar = new ArrayList<>(client.inventory.subList(0, 9));
        beginAuto("抽屉");
        waitFor(() -> client.directlySent == 1);
        drawerGain(9);
        waitFor(() -> client.directlySent == 2);
        drawerGain(12);
        finishPreparedStack(12);
        assertEquals(bar, client.inventory.subList(0, 9));
        assertEquals(SlotSnapshot.empty(12), client.inventory.get(12));
    }

    @Test
    void preexistingMainStackWinsOverMatchingHotbarSurplus() {
        baseInventory();
        client.inventory.set(3, SlotSnapshot.occupied(3, RAW, 9));
        client.inventory.set(14, SlotSnapshot.occupied(14, RAW, 7));
        String plan = command("auto", "test:plate@4", "1");
        assertTrue(plan.contains("第 15 格"), plan);
        assertFalse(plan.contains("第 4 格"), plan);
    }

    @Test
    void drawerWithMissingPlayerWriteCannotStartMachine() {
        drawer(StoragePort.Kind.DRAWER);
        beginAuto("抽屉");
        waitFor(() -> client.directlySent == 1);
        client.quantity--;
        client.inventory.set(9, SlotSnapshot.occupied(9, RAW, 1));
        now += 3_000_000_000L;
        tick();
        assertEquals(TaskState.RECONCILING, state().state());
        assertEquals(1, client.directlySent);
        assertEquals(0, client.opens);
    }

    private void takeWireless() {
        beginAuto("无线终端");
        waitFor(() -> client.opens == 1);
        client.window = 9;
        assertEquals(
            ContainerHookDecision.HOLD_FOR_SYNC,
            motor.onWindowOpen(new ContainerWindowEvent(9, MachineClient.TERMINAL, null, now)));
        motor.onWindowContentsApplied(9, 38, now);
        motor.onCursorApplied(true, now);
        for (int count = 1; count <= 2; count++) {
            int n = count;
            waitFor(() -> client.terminalSends == n);
            client.cursor = SlotSnapshot.occupied(0, RAW, count);
            motor.onNativeHandApplied(now);
        }
        waitFor(() -> client.sent.size() == 1);
        reply(0);
        waitFor(() -> client.closes == 1);
        returnToDevice();
    }

    @Test
    void wirelessSourceReleasesHandAndRestoresSelectionWithoutMovingTheTerminal() {
        wireless();
        List<SlotSnapshot> original = new ArrayList<>(client.inventory.subList(0, 9));
        takeWireless();
        assertEquals(0, client.selected);
        batch(POS, 9, PRODUCT, 1);
        tick();
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state(), () -> state().toString());
        assertEquals(Arrays.asList(0, 2), client.switches);
        assertEquals(original, client.inventory.subList(0, 9));
        assertEquals(SlotSnapshot.occupied(9, PRODUCT, 1), client.inventory.get(9));
    }

    @Test
    void manualSelectionDuringWorkWinsOverRestoration() {
        wireless();
        takeWireless();
        client.selected = 5;
        batch(POS, 9, PRODUCT, 1);
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state());
        assertEquals(5, client.selected);
        assertEquals(singletonList(0), client.switches);
    }

    @Test
    void manualSwitchAwayAndBackStillRelinquishesTheSelection() {
        wireless();
        takeWireless();
        client.selected = 5;
        int index = client.sent.size() - 1;
        pickup(9);
        client.selected = 0;
        client.cursor = SlotSnapshot.empty(0);
        reply(index + 1);
        tick();
        telemetry(true, true);
        tick();
        telemetry(false, true);
        client.slots.set(0, SlotSnapshot.occupied(8, PRODUCT, 1));
        motor.onInventorySlotApplied(9, 8, now);
        tick();
        receive(PRODUCT, 1);
        tick();
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state());
        assertEquals(0, client.selected);
        assertEquals(singletonList(0), client.switches);
    }

    @Test
    void changingWirelessLinkOrFillingHotbarBlocksBeforeDispatch() {
        wireless();
        assertTrue(command("auto", "test:plate@4", "1").contains("无线终端"));
        client.token++;
        assertTrue(command("start").contains("未执行"));
        wireless();
        for (int i = 0; i < 9; i++) if (i != 2) client.inventory.set(i, SlotSnapshot.occupied(i, FINAL, 1));
        assertTrue(command("auto", "test:plate@4", "1").contains("无线终端"));
        assertTrue(command("start").contains("空格"));
        assertEquals(0, client.opens);
        assertTrue(client.switches.isEmpty());
    }

    private void authorizeBox(int count) {
        client.box = true;
        client.aim = NEXT;
        world.setSpatialAccessPolicy(SpatialAccessPolicy.empty());
        String grant = command("source");
        assertTrue(grant.contains("已授权"), grant);
        world.ingestHoloInventoryCache(DIM, NEXT, singletonList(SlotSnapshot.occupied(0, RAW, count)), emptyList())
            .get();
        client.aim = POS;
        assertTrue(command("bind").contains("已绑定"));
    }

    private void openBox(int a, int b) {
        String result = command("start");
        assertTrue(result.contains("已排队"), result);
        task = plugin.latestOrder()
            .get().task.taskId();
        for (int i = 0; i < 20 && client.opens == 0; i++) tick();
        assertEquals(1, client.opens, () -> state().toString());
        assertEquals(NEXT, client.target.position());
        client.slots.set(0, SlotSnapshot.occupied(8, RAW, a));
        client.slots.set(1, b == 0 ? SlotSnapshot.empty(17) : SlotSnapshot.occupied(17, RAW, b));
        client.window = 9;
        assertEquals(
            ContainerHookDecision.HOLD_FOR_SYNC,
            motor.onWindowOpen(new ContainerWindowEvent(9, MachineClient.BOX, null, now)));
        motor.onWindowContentsApplied(9, 38, now);
        motor.onCursorApplied(true, now);
    }

    private void finishBox() {
        for (int i = 0; i < 120 && client.closes == 0
            && !state().state()
                .isTerminal(); i++) {
            int sent = client.sent.size();
            tick();
            if (client.sent.size() > sent) {
                assertEquals(sent + 1, client.sent.size());
                reply(sent);
                reply(sent);
            }
        }
        assertEquals(1, client.closes, () -> state().toString() + " " + client.sent);
        assertEquals(SlotSnapshot.empty(0), client.cursor);
    }

    private void returnToDevice() {
        client.slots.set(0, SlotSnapshot.empty(8));
        client.slots.set(1, SlotSnapshot.empty(17));
        for (int i = 0; i < 35 && client.opens == 1; i++) {
            telemetry(false, true);
            tick();
        }
        assertEquals(2, client.opens, () -> state().toString());
        assertEquals(POS, client.target.position());
        arrive(POS);
    }

    @Test
    void autoTopsUpOnlyTheChosenStackAndUsesThatSlotForProduction() {
        authorizeBox(64);
        client.inventory.set(14, SlotSnapshot.occupied(14, RAW, 1));
        String plan = command("auto", "test:plate@4", "1", "15");
        assertTrue(plan.contains("取 test:iron@2 × 1"), plan);
        assertEquals(0, client.opens);
        openBox(64, 0);
        finishBox();
        assertEquals(
            63,
            client.slots.get(0)
                .count());
        assertEquals(APPROVED, client.inventory.get(14));
        assertEquals(SlotSnapshot.occupied(7, RAW, 2), client.inventory.get(7));
        returnToDevice();
        batch(POS, 14, PRODUCT, 1);
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state());
        assertEquals(
            1,
            plugin.latestOrder()
                .get().received);
        assertEquals(2, client.closes);
        assertEquals(
            0,
            runtime.resourceLockManager()
                .activeLockCount());
    }

    @Test
    void changedDeliverySlotStopsBeforeLiftingAnythingFromStorage() {
        authorizeBox(2);
        client.inventory.set(14, SlotSnapshot.empty(14));
        client.inventory.set(7, SlotSnapshot.empty(7));
        assertTrue(command("auto", "test:plate@4", "1").contains("取 test:iron"));
        openBox(2, 0);
        client.inventory.set(9, SlotSnapshot.occupied(9, PRODUCT, 1));
        tick();
        assertEquals(TaskState.FAILED, state().state());
        assertTrue(client.sent.isEmpty());
        assertEquals(1, client.opens);
    }

    @Test
    void consumedOrMovedDeliveryIsNotReplacedWithAnotherMatchingPlayerStack() {
        authorizeBox(2);
        client.inventory.set(14, SlotSnapshot.empty(14));
        client.inventory.set(7, SlotSnapshot.empty(7));
        assertTrue(command("auto", "test:plate@4", "1").contains("取 test:iron"));
        openBox(2, 0);
        finishBox();
        int clicks = client.sent.size();
        client.inventory.set(9, SlotSnapshot.empty(9));
        client.inventory.set(7, SlotSnapshot.occupied(7, RAW, 2));
        returnToDevice();
        assertEquals(TaskState.FAILED, state().state());
        assertEquals(clicks, client.sent.size());
        assertEquals(2, client.opens);
    }

    @Test
    void realOutputSampleDoesNotDiscountTheRequestedNewAmount() {
        client.inventory.set(8, SlotSnapshot.occupied(8, PRODUCT, 30));
        String plan = command("auto", "9", "1", "15");
        assertTrue(plan.contains("test:plate@4 × 1"), plan);
        assertFalse(plan.contains("从 "));
        assertTrue(command("start").contains("已排队"));
        task = plugin.latestOrder()
            .get().task.taskId();
        tick();
        arrive(POS);
        batch(POS, 14, PRODUCT, 1);
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state());
        assertEquals(SlotSnapshot.occupied(8, PRODUCT, 30), client.inventory.get(8));
        assertEquals(1, client.opens);
    }

    @Test
    void tenProductsUseFiveOnHandAndExactlyFifteenFromTheStore() {
        authorizeBox(15);
        client.inventory.set(14, SlotSnapshot.occupied(14, RAW, 5));
        String plan = command("auto", "test:plate@4", "10", "15");
        assertTrue(plan.contains("取 test:iron@2 × 15"), plan);
        openBox(15, 0);
        finishBox();
        assertEquals(
            0,
            client.slots.get(0)
                .count());
        client.arranging = true;
        returnToDevice();
        for (int i = 0; i < 6; i++) {
            int click = client.sent.size() - 1;
            reply(click);
            if (i == 5) client.arranging = false;
            tick();
            assertEquals(click + 2, client.sent.size(), () -> state().toString());
        }
        for (int slot : new int[] { 9, 10, 11, 12, 13, 15, 16, 17, 18, 19 }) {
            assertEquals(SlotSnapshot.occupied(slot, RAW, 2), client.inventory.get(slot));
            batch(POS, slot, PRODUCT, 1);
        }
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state());
        assertEquals(
            10,
            plugin.latestOrder()
                .get().received);
        assertEquals(SlotSnapshot.occupied(7, RAW, 2), client.inventory.get(7));
        assertEquals(SlotSnapshot.empty(14), client.inventory.get(14));
        assertEquals(2, client.opens);
    }

    @Test
    void excessFromLargePlayerStackReturnsToOriginalSlotWithoutOpeningStorage() {
        client.inventory.set(14, SlotSnapshot.occupied(14, RAW, 5));
        String plan = command("auto", "test:plate@4", "1", "15");
        assertTrue(plan.contains("第 15 格 test:iron@2 × 2"), plan);
        assertTrue(command("start").contains("已排队"));
        task = plugin.latestOrder()
            .get().task.taskId();
        client.arranging = true;
        tick();
        arrive(POS);
        for (int i = 0; i < 4; i++) {
            reply(i);
            if (i == 3) client.arranging = false;
            tick();
        }
        assertEquals(SlotSnapshot.occupied(14, RAW, 3), client.inventory.get(14));
        batch(POS, 9, PRODUCT, 1);
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state());
        assertEquals(1, client.opens);
    }

    @Test
    void automaticWithdrawalSplitsSeveralSourceSlotsIntoTwoBatches() {
        authorizeBox(4);
        client.inventory.set(14, SlotSnapshot.empty(14));
        client.inventory.set(7, SlotSnapshot.empty(7));
        String plan = command("auto", "test:plate@4", "2");
        assertTrue(plan.contains("取 test:iron@2 × 4"), plan);
        openBox(3, 1);
        finishBox();
        assertEquals(
            0,
            client.slots.get(0)
                .count()
                + client.slots.get(1)
                    .count());
        assertEquals(
            2,
            client.inventory.get(9)
                .count());
        assertEquals(
            2,
            client.inventory.get(10)
                .count());
        returnToDevice();
        batch(POS, 9, PRODUCT, 1);
        batch(POS, 10, PRODUCT, 1);
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state());
        assertEquals(
            2,
            plugin.latestOrder()
                .get().received);
    }

    @Test
    void insufficientStockAndRevokedSourceCannotStart() {
        authorizeBox(2);
        client.inventory.set(7, SlotSnapshot.empty(7));
        client.inventory.set(14, SlotSnapshot.empty(14));
        assertTrue(command("auto", "test:plate@4", "2").contains("还需"));
        assertTrue(command("start").contains("失效"));
        assertTrue(command("auto", "test:plate@4", "1").contains("取 test:iron"));
        runtime.storageViews()
            .change(
                world.resolveTarget(DIM, NEXT, null)
                    .get(),
                false);
        assertTrue(command("start").contains("未执行"));
        assertEquals(0, client.opens);
        assertTrue(client.sent.isEmpty());
    }

    @Test
    void lostPickupReceiptStopsBeforeMachineAndNeverRepeatsWithdrawal() {
        authorizeBox(2);
        client.inventory.set(7, SlotSnapshot.empty(7));
        client.inventory.set(14, SlotSnapshot.empty(14));
        assertTrue(command("auto", "test:plate@4", "1").contains("取 test:iron"));
        openBox(2, 0);
        tick();
        assertEquals(1, client.sent.size());
        now += 3_000_000_000L;
        tick();
        reply(0);
        tick();
        assertEquals(TaskState.RECONCILING, state().state());
        assertEquals(1, client.sent.size());
        assertEquals(1, client.opens);
    }

    @Test
    void liveCatalogSelectionShowsKnownDeficitAndMaximumWithoutDispatchingOrConsumingTheSample() {
        client.inventory.set(9, SlotSnapshot.occupied(9, PRODUCT, 1));
        List<SlotSnapshot> before = new ArrayList<>(client.inventory);
        try (TerminalDriver ui = new TerminalDriver(platform.ui, platform.controls(null))) {
            ui.selectRow("背包 · 第 10 格");
            assertEquals(2, ui.maximum());
            assertEquals(0, ui.missing());
            ui.applyAmount("3");
            assertEquals(2, ui.missing());
            assertTrue(ui.shows("缺料明细"));
            ui.click("仅缺料");
            ui.click("全图");
            ui.click("最大");
            assertEquals(0, ui.missing());
            ui.applyAmount("1");
            ui.doubleClick("预览");
            assertTrue(
                runtime.taskKernel()
                    .activeTasks()
                    .isEmpty());
            assertEquals(before, client.inventory);
            assertEquals(0, client.opens);
        }
        assertFalse(command("start").contains("已排队"));
    }

    @Test
    void renderedSelectionBindsOneDeviceAndConfirmsExactlyOneBatchBeforeDispatch() {
        world.setSpatialAccessPolicy(SpatialAccessPolicy.empty());
        try (TerminalDriver ui = new TerminalDriver(platform.ui, platform.controls(null))) {
            ui.click("设备");
            ui.click("绑定设备");
            assertTrue(
                runtime.storageViews()
                    .grantedTargets()
                    .isEmpty());
            ui.pick();
            assertTrue(
                runtime.storageViews()
                    .grantedTargets()
                    .isEmpty());
            ui.click("确认授权");
            assertEquals(
                1,
                runtime.storageViews()
                    .grantedTargets()
                    .size());
            ui.click("返回");
            ui.click("合成终端");
            ui.click("按整堆");
            ui.selectRow("背包 · 第 15 格");
            ui.click("预览");
            assertTrue(ui.shows("test:plate"));
            assertTrue(
                runtime.taskKernel()
                    .activeTasks()
                    .isEmpty());
            ui.click("确认开工");
            task = plugin.latestOrder()
                .get().task.taskId();
            platform.tick(false);
            assertEquals(TaskState.QUEUED, state().state());
            assertEquals(0, client.opens);
        }
        tick();
        arrive(POS);
        batch(POS, 14, PRODUCT, 1);
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state());
        assertEquals(
            1,
            plugin.latestOrder()
                .get().received);
        assertEquals(SlotSnapshot.occupied(7, RAW, 2), client.inventory.get(7));
    }

    @Test
    void screenPreviewCannotStartAfterPlayerChangesTheReservedStack() {
        try (TerminalDriver ui = new TerminalDriver(platform.ui, platform.controls(null))) {
            ui.click("按整堆");
            ui.selectRow("背包 · 第 15 格");
            ui.click("预览");
            client.inventory.set(14, SlotSnapshot.empty(14));
            ui.click("确认开工");
            assertTrue(ui.shows("已变化"));
            assertTrue(
                runtime.taskKernel()
                    .activeTasks()
                    .isEmpty());
        }
        tick();
        assertEquals(0, client.opens);
    }

    @Test
    void localCommandThroughAllGatesRequiresSameStackAndConfirmsConsumedInputWithEarlyWaila() {
        world.setSpatialAccessPolicy(SpatialAccessPolicy.empty());
        assertTrue(command("plan", "15").contains("未执行"));
        assertTrue(command("bind").contains("已绑定"));
        assertTrue(command("plan", "15", "15").contains("重复"));
        assertTrue(command("plan", "15").contains("test:plate"));
        client.inventory.set(14, SlotSnapshot.empty(14));
        assertTrue(command("start").contains("失效"));
        assertEquals(0, client.opens);
        client.inventory.set(14, APPROVED);
        assertTrue(command("plan", "15").contains("test:plate"));
        assertTrue(command("start").contains("已排队"));
        assertTrue(command("start").contains("失效"));
        task = plugin.latestOrder()
            .get().task.taskId();
        tick();
        arrive(POS);
        pickup(14);
        client.cursor = SlotSnapshot.empty(0);
        telemetry(true, true);
        tick();
        assertEquals(2, client.sent.size());
        reply(1);
        tick();
        assertTrue(command("status").contains("设备运行中 3 / 20 tick"));
        telemetry(false, true);
        client.slots.set(0, SlotSnapshot.occupied(8, PRODUCT, 1));
        motor.onInventorySlotApplied(9, 8, now);
        tick();
        int destination = receive(PRODUCT, 1);
        tick();
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state());
        assertTrue(command("status").contains("实收 1 / 1"));
        assertEquals(Arrays.asList(15, 17, 8, client.playerWindowSlot(9, destination)), client.sent);
        assertEquals(SlotSnapshot.occupied(7, RAW, 2), client.inventory.get(7));
        command("revoke");
        assertTrue(command("plan", "8").contains("未执行"));
    }

    @Test
    void negativePlacementReplyWithNoRetainedStackStaysUnresolvedEvenWhenActive() {
        open();
        pickup(14);
        client.cursor = SlotSnapshot.empty(0);
        telemetry(true, true);
        motor.onTransactionConfirmed(9, (short) 101, false, now);
        tick();
        assertEquals(2, client.sent.size());
        motor.onWindowContentsApplied(9, 38, now);
        motor.onCursorApplied(true, now);
        tick();
        assertEquals(TaskState.RECONCILING, state().state());
        assertEquals(2, client.sent.size());
    }

    @Test
    void missingPlacementReplyCannotBeReplacedByAnActiveReportOrAnOldTransaction() {
        open();
        pickup(14);
        client.cursor = SlotSnapshot.empty(0);
        telemetry(true, true);
        reply(0);
        tick();
        now += 3_000_000_000L;
        tick();
        assertEquals(TaskState.RECONCILING, state().state());
        assertEquals(2, client.sent.size());
        assertEquals(
            0,
            plugin.latestOrder()
                .get().received);
    }

    @Test
    void playerPauseWhileHoldingInputDoesNotReplayThePickupOrTouchTheCursor() {
        open();
        client.inventory.set(14, SlotSnapshot.empty(14));
        client.cursor = SlotSnapshot.occupied(0, RAW, 2);
        reply(0);
        runtime.runtimeTaskKernel()
            .pauseAllByPlayer();
        tick();
        assertEquals(TaskState.PAUSED, state().state());
        runtime.taskKernel()
            .resumeTask(task);
        tick();
        assertEquals(TaskState.FAILED, state().state());
        assertEquals(SlotSnapshot.occupied(0, RAW, 2), client.cursor);
        assertEquals(1, client.sent.size());
        assertEquals(0, client.closes);
    }

    @Test
    void delayedInputClearDoesNotBlockConfirmedOutput() {
        load();
        telemetry(true, true);
        tick();
        telemetry(false, true);
        client.slots.set(0, SlotSnapshot.occupied(8, PRODUCT, 1));
        motor.onInventorySlotApplied(9, 8, now);
        tick();
        assertEquals(3, client.sent.size());
        assertEquals(8, client.sent.get(2));
        receive(PRODUCT, 1);
        tick();
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state());
        assertEquals(
            1,
            plugin.latestOrder()
                .get().received);
    }

    @Test
    void commandCannotOverrideAnExplicitReadOnlyRule() {
        world.setSpatialAccessPolicy(
            new SpatialAccessPolicy(
                singletonList(
                    SpatialAccessRule.allowBlock("read", DIM, POS, null, EnumSet.of(AccessCapability.VIEW)))));
        assertTrue(command("bind").contains("区域权限"));
        assertTrue(command("plan", "15").contains("未执行"));
        assertTrue(command("start").contains("失效"));
        assertEquals(0, client.opens);
        assertTrue(client.sent.isEmpty());
    }

    @Test
    void refusedDestinationStopsBeforeLiftingAnyStack() {
        client.accepts = false;
        open();
        tick();
        assertEquals(TaskState.FAILED, state().state());
        assertEquals(APPROVED, client.inventory.get(14));
        assertEquals(SlotSnapshot.empty(0), client.cursor);
        assertTrue(client.sent.isEmpty());
    }

    @Test
    void wrongStackInDestinationDoesNotCountAsConsumption() {
        open();
        pickup(14);
        client.cursor = SlotSnapshot.empty(0);
        client.slots.set(1, SlotSnapshot.occupied(17, PRODUCT, 2));
        reply(1);
        tick();
        assertEquals(TaskState.RECONCILING, state().state());
        assertEquals(2, client.sent.size());
    }

    private void submit() {
        task = plugin
            .submitSingleMachine(
                POS,
                Material.item(PRODUCT),
                preferences,
                singletonList(APPROVED),
                50,
                now,
                now + 5_000_000_000L)
            .taskId();
        tick();
    }

    private void open() {
        submit();
        assertEquals(
            1,
            client.opens,
            () -> state().terminalReasonCode()
                .orElse(state().summary()));
        arrive(POS);
    }

    private void sync() {
        motor.onWindowItemsSynced(9, client.slots, client.inventory, client.cursor, now);
    }

    private void reply(int index) {
        motor.onTransactionConfirmed(9, (short) (100 + index), true, now);
    }

    private void pickup(int source) {
        int index = client.sent.size() - 1;
        assertEquals(client.playerWindowSlot(9, source), client.sent.get(index));
        SlotSnapshot stack = client.inventory.get(source);
        client.cursor = SlotSnapshot.occupied(
            0,
            stack.itemKey()
                .get(),
            stack.count());
        client.inventory.set(source, SlotSnapshot.empty(source));
        reply(index);
        tick();
        assertEquals(index + 2, client.sent.size(), () -> state().summary());
        assertEquals(17, client.sent.get(index + 1));
    }

    private void load() {
        open();
        assertEquals(1, client.sent.size(), () -> state().summary());
        pickup(14);
        client.slots.set(1, SlotSnapshot.occupied(17, RAW, 2));
        client.cursor = SlotSnapshot.empty(0);
        reply(1);
        tick();
        assertEquals(TaskState.WAITING, state().state(), () -> state().summary());
        assertEquals(
            0,
            runtime.resourceLockManager()
                .activeLockCount());
    }

    private void run() {
        load();
        telemetry(true, true);
        client.slots.set(1, SlotSnapshot.empty(17));
        motor.onInventorySlotApplied(9, 17, now);
        tick();
        assertEquals(TaskState.WAITING, state().state());
        telemetry(false, true);
        tick();
        assertEquals(TaskState.WAITING, state().state());
        client.slots.set(0, SlotSnapshot.occupied(8, PRODUCT, 1));
        motor.onInventorySlotApplied(9, 8, now);
        tick();
        assertEquals(3, client.sent.size(), () -> state().summary());
        assertEquals(8, client.sent.get(2));
    }

    @Test
    void extendedSaveFieldsIdentifyStatusWithoutCombiningSteamAndEnergy() {
        TargetRef target = world.resolveTarget(DIM, POS, null)
            .get();
        assertEquals(
            1024L,
            world.latestTelemetry(target)
                .get()
                .energyStored()
                .value()
                .get()
                .longValue());
        assertEquals(
            "0",
            world.latestTelemetry(target)
                .get()
                .attributes()
                .get("steamStored")
                .value()
                .get());
        assertTrue(
            world.latestTelemetry(target)
                .get()
                .allowedToWork()
                .value()
                .get());
    }

    @Test
    void missingMappingNeverFallsBackToListOrder() {
        client.mapped = false;
        open();
        assertTrue(client.sent.isEmpty());
        assertEquals(TaskState.FAILED, state().state());
    }

    @Test
    void earlyStopWithPendingLoadNeverResubmitsOrCollects() {
        open();
        runtime.taskKernel()
            .triggerEmergencyStop("test");
        reply(0);
        tick();
        assertEquals(1, client.sent.size());
        assertFalse(
            runtime.taskKernel()
                .unresolvedRestrictions()
                .isEmpty());
        assertEquals(0, client.closes);
    }

    @Test
    void changedWindowOrInstanceInvalidatesTheWait() {
        load();
        client.instance++;
        telemetry(true, true);
        tick();
        assertEquals(TaskState.FAILED, state().state());
        assertEquals(2, client.sent.size());
    }

    @Test
    void plainProviderCanIdentifyLocalModelAndOutputMayArriveBeforeIdle() {
        extended = false;
        telemetry(false, true);
        TargetRef target = world.resolveTarget(DIM, POS, null)
            .get();
        assertEquals(
            "CLIENT_WORLD",
            world.latestTelemetry(target)
                .get()
                .attributes()
                .get("metaTileIdSource")
                .value()
                .get());
        load();
        telemetry(true, true);
        tick();
        client.slots.set(1, SlotSnapshot.empty(17));
        client.slots.set(0, SlotSnapshot.occupied(8, PRODUCT, 1));
        sync();
        tick();
        assertEquals(2, client.sent.size());
        telemetry(false, true);
        tick();
        assertEquals(3, client.sent.size());
    }

    @Test
    void manualResumeReopensAndNeverReloadsConfirmedMaterials() {
        load();
        telemetry(true, true);
        tick();
        runtime.runtimeTaskKernel()
            .pauseAllByPlayer();
        client.window = 0;
        tick();
        assertEquals(TaskState.PAUSED, state().state());
        assertEquals(1, client.opens);
        runtime.taskKernel()
            .resumeTask(task);
        tick();
        assertEquals(2, client.opens);
        client.slots.set(1, SlotSnapshot.empty(17));
        arrive(POS);
        assertEquals(TaskState.WAITING, state().state());
        assertEquals(2, client.sent.size());
        telemetry(false, true);
        client.slots.set(0, SlotSnapshot.occupied(8, PRODUCT, 1));
        sync();
        tick();
        assertEquals(3, client.sent.size());
        assertEquals(8, client.sent.get(2));
    }

    @Test
    void localModelConflictStopsBeforeDispatch() {
        now++;
        Map<String, String> fields = new HashMap<>();
        fields.put("mID", "28");
        world
            .onTelemetryPacketReceived(new TelemetryPacketPayload(POS.x(), POS.y(), POS.z(), "test:tile", fields, now));
        assertThrows(IllegalStateException.class, this::submit);
        assertEquals(0, client.opens);
    }

    @Test
    void realGatesObserveRunAndVerifyExactlyOneReceiptAtEachEnd() {
        run();
        reply(0);
        tick();
        assertEquals(0, client.closes);
        assertEquals(3, client.sent.size());
        receive(PRODUCT, 1);
        tick();
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state(), () -> state().summary());
        assertEquals(1, client.closes);
        assertEquals(4, client.sent.size());
        assertEquals(SlotSnapshot.occupied(7, RAW, 2), client.inventory.get(7));
        assertTrue(
            runtime.taskKernel()
                .unresolvedRestrictions()
                .isEmpty());
    }

    @Test
    void rejectsOldOutputAndDoesNotClearIt() {
        client.slots.set(0, SlotSnapshot.occupied(8, PRODUCT, 1));
        open();
        assertTrue(client.sent.isEmpty());
        assertEquals(TaskState.FAILED, state().state());
    }

    @Test
    void noAlternateBackpackSourceMayReplaceTheApprovedSlot() {
        client.inventory.set(14, SlotSnapshot.empty(14));
        open();
        assertEquals(TaskState.FAILED, state().state());
        assertTrue(client.sent.isEmpty());
    }

    @Test
    void unverifiedTransportCannotEvenOpen() {
        client.verified = false;
        submit();
        tick();
        assertEquals(0, client.opens);
        assertEquals(TaskState.FAILED, state().state());
    }

    @Test
    void differentPlayerSlotCausesIsolationInsteadOfASecondAttempt() {
        open();
        client.slots.set(1, SlotSnapshot.occupied(17, RAW, 2));
        client.inventory.set(7, SlotSnapshot.empty(7));
        reply(0);
        tick();
        assertEquals(TaskState.RECONCILING, state().state());
        assertFalse(
            runtime.taskKernel()
                .unresolvedRestrictions()
                .isEmpty());
        assertEquals(1, client.sent.size());
    }

    @Test
    void conflictingSaveAndLiveFlagsCannotAuthorizePickup() {
        load();
        now++;
        Map<String, String> fields = new HashMap<>();
        fields.put("mWorks", "1");
        fields.put("isAllowedToWorkSingleBlock", "true");
        fields.put("isActiveSingleBlock", "true");
        fields.put("stutteringSingleBlock", "false");
        fields.put("blockedSteamVentSingleBlock", "false");
        world
            .onTelemetryPacketReceived(new TelemetryPacketPayload(POS.x(), POS.y(), POS.z(), "test:tile", fields, now));
        tick();
        assertEquals(TaskState.FAILED, state().state());
        assertEquals(2, client.sent.size());
    }

    @Test
    void disabledDuringWorkStopsTheOrder() {
        load();
        telemetry(true, true);
        tick();
        telemetry(false, false);
        tick();
        assertEquals(TaskState.FAILED, state().state());
        assertEquals(2, client.sent.size());
    }

    @Test
    void noStartReportCannotTurnOldStockIntoOutput() {
        load();
        client.slots.set(0, SlotSnapshot.occupied(8, PRODUCT, 1));
        sync();
        telemetry(false, true);
        tick();
        assertEquals(TaskState.WAITING, state().state());
        now += 5_000_000_000L;
        tick();
        assertEquals(
            "PASSIVE_WAIT_TIMEOUT",
            state().terminalReasonCode()
                .get());
        assertEquals(2, client.sent.size());
    }

    @Test
    void deniedInsertionBlocksBeforeOpening() {
        world.setSpatialAccessPolicy(
            new SpatialAccessPolicy(
                singletonList(
                    SpatialAccessRule.allowBlock(
                        "read",
                        DIM,
                        POS,
                        null,
                        EnumSet.of(AccessCapability.VIEW, AccessCapability.OPEN)))));
        assertThrows(IllegalStateException.class, this::submit);
        assertEquals(0, client.opens);
    }

    private MachineOrderPlan chain(long amount, List<SlotSnapshot> selected) {
        telemetry(NEXT, false, true);
        plugin.bindMachine(
            world.resolveTarget(DIM, NEXT, null)
                .get(),
            emptyMap(),
            now);
        return plugin.previewMachineOrder(
            new LinkedHashSet<>(Arrays.asList(POS, NEXT)),
            Material.item(FINAL),
            amount,
            preferences,
            selected,
            100,
            now);
    }

    private void startOrder(MachineOrderPlan order) {
        task = plugin.submitMachineOrder(order, now, now + 10_000_000_000L)
            .taskId();
        assertThrows(IllegalStateException.class, () -> plugin.submitMachineOrder(order, now, now + 10_000_000_000L));
        tick();
        arrive(POS);
    }

    private void arrive(BlockPos3 pos) {
        client.window = 9;
        assertEquals(
            ContainerHookDecision.HOLD_FOR_SYNC,
            motor.onWindowOpen(new ContainerWindowEvent(9, TYPE, null, now)));
        motor.onWindowContentsApplied(9, 38, now);
        motor.onCursorApplied(true, now);
        tick();
    }

    private int batch(BlockPos3 pos, int source, ItemKey product, int quantity) {
        int destination = confirmBatch(pos, source, product, quantity);
        tick();
        return destination;
    }

    private int confirmBatch(BlockPos3 pos, int source, ItemKey product, int quantity) {
        int index = client.sent.size() - 1;
        pickup(source);
        // No positive input delta is ever visible. The server consumed the stack immediately.
        client.cursor = SlotSnapshot.empty(0);
        reply(index + 1);
        tick();
        assertEquals(TaskState.WAITING, state().state(), () -> state().summary());
        telemetry(pos, true, true);
        tick();
        telemetry(pos, false, true);
        client.slots.set(0, SlotSnapshot.occupied(8, product, quantity));
        motor.onInventorySlotApplied(9, 8, now);
        tick();
        assertEquals(index + 3, client.sent.size(), () -> state().summary());
        return receive(product, quantity);
    }

    private int receive(ItemKey product, int quantity) {
        long before = plugin.latestOrder()
            .get().received;
        int index = client.sent.size() - 1;
        assertEquals(8, client.sent.get(index));
        client.slots.set(0, SlotSnapshot.empty(8));
        client.cursor = SlotSnapshot.occupied(0, product, quantity);
        reply(index);
        tick();
        assertEquals(index + 2, client.sent.size(), () -> state().summary());
        assertEquals(
            before,
            plugin.latestOrder()
                .get().received);
        int destination = client.unpack(client.sent.get(index + 1));
        client.cursor = SlotSnapshot.empty(0);
        client.inventory.set(destination, SlotSnapshot.occupied(destination, product, quantity));
        reply(index + 1);
        reply(index + 1);
        return destination;
    }

    @Test
    void fasterRouteNeedingMergedIntermediatesLosesBeforeScoring() {
        MachineOrderPlan order = chain(4, Arrays.asList(APPROVED, client.inventory.get(7)));
        assertEquals("wire", order.plan.root.selected.get().recipe.id);
        assertEquals(2, order.plan.reservations.size());
        assertEquals("faster-bulk-wire", order.plan.root.candidates.get(0).recipe.id);
        assertFalse(order.plan.root.candidates.get(0).cost.isPresent());
        assertTrue(
            order.plan.root.candidates.get(0).inputs.get(0).candidates.get(0).reasons.get(0)
                .contains("不能拆堆或拼堆"));
        assertEquals(0, client.opens);
    }

    @Test
    void existingApprovedIntermediateCanSupplyBulkRouteWithoutProducingAnotherOne() {
        SlotSnapshot rawPlate = SlotSnapshot.occupied(12, PRODUCT, 2);
        MachineOrderPlan order = chain(3, singletonList(rawPlate));
        assertEquals("faster-bulk-wire", order.plan.root.selected.get().recipe.id);
        assertEquals(1, order.batchCount());
        assertEquals(4, order.expected);
        assertEquals(0, client.opens);
    }

    @Test
    void twoMachinesFourBatchesUseOnlyConfirmedIntermediateSlotsAndAccountForSurplus() {
        client.inventory.set(6, SlotSnapshot.occupied(6, PRODUCT, 1));
        MachineOrderPlan order = chain(3, Arrays.asList(APPROVED, client.inventory.get(7)));
        assertEquals(4, order.batchCount());
        assertEquals(4, order.expected);
        assertEquals(0, client.opens);
        startOrder(order);
        int first = batch(POS, 14, PRODUCT, 1);
        int second = batch(POS, 7, PRODUCT, 1);
        assertEquals(1, client.closes);
        assertEquals(1, client.opens);
        MachineOrderProgress halfway = plugin.latestOrder()
            .get();
        assertEquals(2, halfway.completedBatches);
        assertEquals(0, halfway.received);
        tick();
        assertEquals(2, client.opens);
        arrive(NEXT);
        batch(NEXT, first, FINAL, 2);
        batch(NEXT, second, FINAL, 2);
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state(), () -> state().summary());
        assertEquals(2, client.closes);
        assertEquals(16, client.sent.size());
        assertEquals(4, java.util.Collections.frequency(client.sent, 17));
        assertEquals(SlotSnapshot.occupied(6, PRODUCT, 1), client.inventory.get(6));
        MachineOrderProgress finalState = plugin.latestOrder()
            .get();
        assertEquals(3, finalState.requested);
        assertEquals(4, finalState.completedBatches);
        assertEquals(4, finalState.received);
        assertEquals(0, halfway.received);
        assertEquals(
            0,
            runtime.resourceLockManager()
                .activeLockCount());
    }

    @Test
    void pauseJustAfterPickupRequiresNewWindowAndPreservesTheConfirmedBatch() {
        startOrder(chain(2, singletonList(APPROVED)));
        int destination = confirmBatch(POS, 14, PRODUCT, 1);
        runtime.runtimeTaskKernel()
            .pauseAllByPlayer();
        client.window = 0;
        tick();
        assertEquals(TaskState.PAUSED, state().state());
        assertEquals(4, client.sent.size());
        runtime.taskKernel()
            .resumeTask(task);
        tick();
        assertEquals(
            1,
            plugin.latestOrder()
                .get().completedBatches);
        assertEquals(0, client.closes);
        assertEquals(2, client.opens);
        assertEquals(4, client.sent.size());
        arrive(NEXT);
        batch(NEXT, destination, FINAL, 2);
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state(), () -> state().summary());
        assertEquals(
            2,
            plugin.latestOrder()
                .get().received);
        assertEquals(8, client.sent.size());
    }

    @Test
    void staleNextStationWaitsWithoutClicksOrLocksUntilNewObservation() {
        startOrder(chain(2, singletonList(APPROVED)));
        int destination = batch(POS, 14, PRODUCT, 1);
        now += 2_500_000_000L;
        tick();
        tick();
        assertEquals(TaskState.WAITING, state().state(), () -> state().summary());
        assertEquals(1, client.opens);
        assertEquals(4, client.sent.size());
        assertEquals(
            0,
            runtime.resourceLockManager()
                .activeLockCount());
        telemetry(NEXT, false, true);
        tick();
        assertEquals(2, client.opens);
        arrive(NEXT);
        batch(NEXT, destination, FINAL, 2);
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state(), () -> state().summary());
    }

    @Test
    void staleNextStationCannotStartOnNewDisabledEvidence() {
        startOrder(chain(2, singletonList(APPROVED)));
        batch(POS, 14, PRODUCT, 1);
        now += 2_500_000_000L;
        tick();
        assertEquals(TaskState.WAITING, state().state());
        telemetry(NEXT, false, false);
        tick();
        tick();
        assertEquals(TaskState.FAILED, state().state());
        assertEquals(1, client.opens);
        assertEquals(4, client.sent.size());
    }

    @Test
    void expiredOrderCannotOpenNextMachineAfterLateObservation() {
        startOrder(chain(2, singletonList(APPROVED)));
        batch(POS, 14, PRODUCT, 1);
        now += 2_500_000_000L;
        tick();
        assertEquals(TaskState.WAITING, state().state());
        now += 7_500_000_000L;
        telemetry(NEXT, false, true);
        tick();
        assertEquals(
            "PASSIVE_WAIT_TIMEOUT",
            state().terminalReasonCode()
                .get());
        assertEquals(1, client.opens);
        assertEquals(4, client.sent.size());
    }

    @Test
    void failedNewSelectionAlsoInvalidatesEarlierPreview() {
        MachineOrderPlan order = chain(2, singletonList(APPROVED));
        assertThrows(
            IllegalArgumentException.class,
            () -> plugin.previewBound(Material.item(PRODUCT), 1, preferences, emptySet(), 10, now));
        assertThrows(IllegalStateException.class, () -> plugin.submitMachineOrder(order, now, now + 10_000_000_000L));
        assertEquals(0, client.opens);
    }

    @Test
    void cannotSubstituteAnIdenticalStackWhenChangingMachines() {
        startOrder(chain(2, singletonList(APPROVED)));
        int confirmed = batch(POS, 14, PRODUCT, 1);
        client.inventory.set(confirmed, SlotSnapshot.empty(confirmed));
        client.inventory.set(6, SlotSnapshot.occupied(6, PRODUCT, 1));
        tick();
        arrive(NEXT);
        assertEquals(TaskState.FAILED, state().state());
        assertEquals(4, client.sent.size());
        assertEquals(
            0,
            plugin.latestOrder()
                .get().received);
    }

    @Test
    void unavailableFutureStackStopsBeforeEvenTheFirstDeposit() {
        MachineOrderPlan order = plugin.previewMachineOrder(
            singleton(POS),
            Material.item(PRODUCT),
            2,
            preferences,
            Arrays.asList(APPROVED, client.inventory.get(7)),
            100,
            now);
        client.inventory.set(7, SlotSnapshot.empty(7));
        startOrder(order);
        assertEquals(TaskState.FAILED, state().state());
        assertTrue(client.sent.isEmpty());
    }

    @Test
    void noAutoRepeatWhenSecondBatchEffectIsUncertain() {
        MachineOrderPlan order = plugin.previewMachineOrder(
            singleton(POS),
            Material.item(PRODUCT),
            2,
            preferences,
            Arrays.asList(APPROVED, client.inventory.get(7)),
            100,
            now);
        startOrder(order);
        batch(POS, 14, PRODUCT, 1);
        assertEquals(5, client.sent.size());
        reply(0);
        tick();
        assertEquals(5, client.sent.size());
        now += 3_000_000_000L;
        tick();
        assertEquals(TaskState.RECONCILING, state().state());
        assertEquals(
            1,
            plugin.latestOrder()
                .get().received);
        assertEquals(
            1,
            plugin.latestOrder()
                .get().completedBatches);
        assertEquals(5, client.sent.size());
        assertFalse(
            runtime.taskKernel()
                .unresolvedRestrictions()
                .isEmpty());
    }

    @Test
    void rejectsUnusableStackSizesAndExtraSourcesBeforeOpening() {
        assertThrows(IllegalArgumentException.class, () -> chain(3, singletonList(SlotSnapshot.occupied(14, RAW, 4))));
        assertThrows(IllegalArgumentException.class, () -> chain(2, Arrays.asList(APPROVED, client.inventory.get(7))));
        assertThrows(IllegalArgumentException.class, () -> chain(3, Arrays.asList(APPROVED, APPROVED)));
        assertEquals(0, client.opens);
        assertTrue(
            runtime.taskKernel()
                .activeTasks()
                .isEmpty());
    }

    private static final class MachineClient extends SimulatedClient
        implements WindowTransport, BlockTransferTransport {

        static final String BOX = "cpw.mods.ironchest.ContainerIronChest";
        boolean box;
        static final String TERMINAL = "appeng.container.implementations.ContainerMEMonitorable";
        StoragePort.Kind drawer;
        int quantity = 9;
        int directlySent;
        long token;
        int terminalSends;
        int selected = -1;
        List<Integer> switches = new ArrayList<>();
        java.util.function.Function<BlockPos3, Optional<ContainerInventorySnapshot>> sample;

        @Override
        public Optional<HotbarState> hotbar() {
            if (selected == -1) return Optional.empty();
            int empty = selected;
            if (inventory.get(selected)
                .count() > 0) {
                empty = -1;
                for (int i = 0; i < 9; i++) if (inventory.get(i)
                    .count() == 0) {
                        empty = i;
                        break;
                    }
            }
            return Optional.of(new HotbarState(selected, empty));
        }

        @Override
        public int selectedHotbarSlot() {
            return selected;
        }

        @Override
        public void sendSelectHotbarSlot(int slot) {
            switches.add(slot);
            selected = slot;
        }

        @Override
        public long heldTerminalToken() {
            return selected == 2 ? token : 0;
        }

        @Override
        public boolean networkWindow() {
            return target != null && target.endpointId()
                .isPresent();
        }

        @Override
        public int cursorStackLimit(ItemKey key) {
            return 64;
        }

        @Override
        public boolean canTakeOne(ItemKey item) {
            return networkWindow() && RAW.equals(item);
        }

        @Override
        public String sendCustomProtocolTransfer(String adapter, int id, TargetRef ref, Map<String, String> params) {
            assertEquals("TAKE_SINGLE", params.get("operationDirection"));
            assertEquals(2, selected);
            terminalSends++;
            return "await";
        }

        @Override
        public Optional<BlockTransferTransport> blockTransfers() {
            return Optional.of(this);
        }

        @Override
        public Optional<Vec3d> aim(TargetRef ref, Map<String, String> params) {
            return Optional.of(new Vec3d(0.5, 64.5, 2));
        }

        @Override
        public void bind(java.util.function.Function<BlockPos3, Optional<ContainerInventorySnapshot>> sample,
            java.util.function.Function<TargetRef, Optional<StoragePort>> ports,
            java.util.function.Function<FluidKey, Optional<CarrierFill>> carriers) {
            this.sample = sample;
        }

        @Override
        public void reset() {}

        @Override
        public boolean supports(String id) {
            return true;
        }

        @Override
        public boolean supportsProtocolAdapter(String id) {
            return true;
        }

        @Override
        public String refusal(TargetRef ref, Map<String, String> params) {
            return null;
        }

        @Override
        public boolean stillCurrent(TargetRef ref) {
            return NEXT.equals(ref.position());
        }

        @Override
        public Optional<StoragePort> storagePort(DimensionId dim, BlockPos3 pos, String endpoint) {
            return drawer == null || !NEXT.equals(pos) ? Optional.empty()
                : Optional.of(new StoragePort(drawer, BlockFace.NORTH));
        }

        @Override
        public void sampleDirectStorage(WorldPerceptionService world, BlockPos3 pos) {
            world.ingestClientWorldInventory(DIM, pos, null, stock(), emptyList());
        }

        List<SlotSnapshot> stock() {
            return singletonList(SlotSnapshot.occupied(0, RAW, quantity));
        }

        @Override
        public Optional<DirectStorageSnapshot> readDirectBlockStorage(BlockPos3 pos) {
            return sample.apply(pos)
                .map(s -> new DirectStorageSnapshot(s.itemSlots(), s.fluidSlots()));
        }

        @Override
        public void sendDirectBlockInteraction(String adapter, BlockPos3 pos, BlockFace face,
            Map<String, String> params) {
            assertEquals(NEXT, pos);
            assertEquals("1", params.get("expectedDeltaUnits"));
            directlySent++;
        }

        boolean arranging;
        BlockPos3 aim = POS;

        boolean atBox() {
            return box && target != null && NEXT.equals(target.position());
        }

        @Override
        public boolean isAdapterAvailable(String id) {
            return "iron_chest_window".equals(id);
        }

        final List<Integer> sent = new ArrayList<>();
        boolean verified = true;
        boolean mapped = true;
        boolean accepts = true;

        @Override
        public boolean canPlaceFromPlayer(int source, int target) {
            return accepts && target == 17
                && inventory.get(source)
                    .count() > 0;
        }

        MachineClient() {
            verifiedWindow = true;
            slots = new ArrayList<>(Arrays.asList(SlotSnapshot.empty(8), SlotSnapshot.empty(17)));
            inventory = new ArrayList<>(inventory);
            inventory.set(14, APPROVED);
            inventory.set(7, SlotSnapshot.occupied(7, RAW, 2));
        }

        @Override
        public Optional<PhysicalBlockInfo> inspectBlock(DimensionId dimension, BlockPos3 position) {
            if (drawer != null && NEXT.equals(position)) return Optional.of(
                PhysicalBlockInfo.builder(position)
                    .blockRegistryName("test:drawer")
                    .instanceToken(instance)
                    .category(PhysicalBlockInfo.ContainerCategory.DIRECT_STORAGE)
                    .build());
            if (box && NEXT.equals(position)) return Optional.of(
                PhysicalBlockInfo.builder(position)
                    .blockRegistryName("test:box")
                    .instanceToken(instance)
                    .category(PhysicalBlockInfo.ContainerCategory.LOCAL_CHEST)
                    .build());
            if (!POS.equals(position) && !NEXT.equals(position)) return Optional.empty();
            return Optional.of(
                PhysicalBlockInfo.builder(position)
                    .blockRegistryName("test:press")
                    .category(PhysicalBlockInfo.ContainerCategory.GT_SINGLEBLOCK)
                    .tileTypeId("test:tile")
                    .componentId(POS.equals(position) ? 27 : 28)
                    .instanceToken(instance)
                    .build());
        }

        @Override
        public String currentOpenContainerType() {
            return window == 0 ? "" : networkWindow() ? TERMINAL : atBox() ? BOX : SingleMachineFlowTest.TYPE;
        }

        private TargetRef target;

        @Override
        public Optional<BlockPos3> crosshairBlockPosition() {
            return Optional.of(aim);
        }

        public Optional<WindowTransport> windowTransport() {
            return Optional.of(this);
        }

        public boolean supports(ActionKind kind, TargetRef ref, Map<String, String> params) {
            if (ref.endpointId()
                .isPresent() && kind == ActionKind.OPEN_CONTAINER)
                return selected == 2 && token > 0 && TERMINAL.equals(params.get("expectedContainerType"));
            if (box && NEXT.equals(ref.position()) && kind == ActionKind.OPEN_CONTAINER)
                return BOX.equals(params.get("expectedContainerType"));
            return verified && (kind == ActionKind.OPEN_CONTAINER ? "MAPPED_SLOTS".equals(params.get("windowMode"))
                : matches(window, ref));
        }

        public void prepareOpen(TargetRef ref, Map<String, String> params) {
            target = ref;
        }

        public boolean observeDisplay(ContainerWindowEvent event) {
            return window == event.windowId();
        }

        public Optional<ContainerWindowEvent> identify(int id, int count, long now) {
            return Optional.of(new ContainerWindowEvent(id, currentOpenContainerType(), target.position(), now));
        }

        public boolean matches(int id, TargetRef ref) {
            return id == 9 && window == 9 && ref.equals(target);
        }

        public boolean enterSilentMode(int id, TargetRef ref) {
            return matches(id, ref);
        }

        public void release() {}

        public boolean sending() {
            return false;
        }

        public boolean machineWindow() {
            return !atBox() && !networkWindow();
        }

        public int playerWindowSlot(int id, int index) {
            return index < 8 ? index : (index < 16 ? index + 1 : index + 2);
        }

        int unpack(int number) {
            for (int i = 0; i < 36; i++) if (playerWindowSlot(9, i) == number) return i;
            throw new AssertionError("Not a player slot");
        }

        public Optional<WindowLayout> mappedLayout() {
            if (!mapped || target == null || atBox() || networkWindow()) return Optional.empty();
            Map<Integer, Integer> bag = new HashMap<>();
            for (int i = 0; i < 36; i++) bag.put(i, playerWindowSlot(9, i));
            return Optional.of(
                new WindowLayout(
                    target.position(),
                    38,
                    java.util.Collections.singletonMap(5, 17),
                    java.util.Collections.singletonMap(6, 8),
                    bag));
        }

        public Map<Integer, Integer> backingSlots(int id, TargetRef ref) {
            return mappedLayout().map(WindowLayout::backing)
                .orElse(emptyMap());
        }

        @Override
        public short sendWindowClick(int id, int index, int button, int mode) {
            assertEquals(9, id);
            assertEquals(0, mode);
            if (networkWindow()) {
                int slot = unpack(index);
                assertTrue(slot >= 9);
                inventory.set(
                    slot,
                    SlotSnapshot.occupied(
                        slot,
                        RAW,
                        inventory.get(slot)
                            .count() + cursor.count()));
                cursor = SlotSnapshot.empty(0);
            } else if (atBox()) {
                if (index == 8 || index == 17) {
                    int row = index == 8 ? 0 : 1;
                    long stack = slots.get(row)
                        .count();
                    long moved = cursor.count() > 0 ? -1 : button == 1 ? (stack + 1) / 2 : stack;
                    slots.set(
                        row,
                        stack == moved ? SlotSnapshot.empty(index) : SlotSnapshot.occupied(index, RAW, stack - moved));
                    cursor = SlotSnapshot.occupied(0, RAW, cursor.count() + moved);
                } else {
                    int slot = unpack(index);
                    inventory.set(
                        slot,
                        SlotSnapshot.occupied(
                            slot,
                            RAW,
                            inventory.get(slot)
                                .count() + cursor.count()));
                    cursor = SlotSnapshot.empty(0);
                }
            } else if (arranging) {
                int slot = unpack(index);
                if (cursor.count() == 0) {
                    cursor = SlotSnapshot.occupied(
                        0,
                        inventory.get(slot)
                            .itemKey()
                            .get(),
                        inventory.get(slot)
                            .count());
                    inventory.set(slot, SlotSnapshot.empty(slot));
                } else {
                    long delta = button == 1 ? 1 : cursor.count();
                    inventory.set(
                        slot,
                        SlotSnapshot.occupied(
                            slot,
                            cursor.itemKey()
                                .get(),
                            inventory.get(slot)
                                .count() + delta));
                    cursor = cursor.count() == delta ? SlotSnapshot.empty(0)
                        : SlotSnapshot.occupied(
                            0,
                            cursor.itemKey()
                                .get(),
                            cursor.count() - delta);
                }
            } else assertEquals(0, button);
            sent.add(index);
            return (short) (99 + sent.size());
        }
    }
}
