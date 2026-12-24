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
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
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
import com.gtnhflow.platform.motor.adapter.ModularUiProtocolAdapter;
import com.gtnhflow.platform.perception.PerceptionConfig;
import com.gtnhflow.platform.perception.PhysicalBlockInfo;
import com.gtnhflow.platform.perception.SpatialAccessPolicy;
import com.gtnhflow.platform.perception.SpatialAccessRule;
import com.gtnhflow.platform.perception.WorldPerceptionService;
import com.gtnhflow.platform.runtime.PlatformRuntime;
import com.gtnhflow.platform.runtime.RuntimeConfig;
import com.gtnhflow.platform.ui.UiHost;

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
    private TaskId task;
    private boolean extended = true;

    @BeforeEach
    void setup(@TempDir Path logs) {
        diagnostics = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(logs),
            new NioDiagnosticsFileSystem(),
            clock,
            DiagnosticsHealthListener.noop());
        world = new WorldPerceptionService(PerceptionConfig.defaults(), clock, client, null, diagnostics);
        motor = new PlatformMotorService(
            clock,
            client,
            diagnostics,
            (lease, time) -> runtime.permitIssuer()
                .renewLease(lease, time),
            singletonList(new ModularUiProtocolAdapter(true)));
        UiHost ui = new UiHost(diagnostics, clock::clientTick, clock::monotonicNanos);
        runtime = new PlatformRuntime(
            clock,
            RuntimeConfig.defaults(),
            world,
            motor,
            world,
            diagnostics,
            ui.registry(),
            ui.kit(),
            null);
        runtime.sessionManager()
            .addListener(motor);
        runtime.sessionManager()
            .addListener(world);
        WorldKey profile = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "test", "owner");
        runtime.sessionManager()
            .onWorldJoined(profile, DIM);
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
        runtime.pluginLifecycleHost()
            .registerPlugin(plugin);
        runtime.actionSupportPolicy()
            .registerPluginWhitelist(plugin.pluginId(), plugin::rejectionReason);
        plugin.bindMachine(
            world.resolveTarget(DIM, POS, null)
                .get(),
            emptyMap(),
            now);
    }

    @AfterEach
    void close() {
        runtime.sessionManager()
            .endSession("done");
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
        runtime.onClientTick();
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
        client.window = 9;
        assertEquals(
            ContainerHookDecision.SUPPRESS_GUI_OPEN,
            motor.onWindowOpen(new ContainerWindowEvent(9, TYPE, POS, now)));
        sync();
        tick();
    }

    private void sync() {
        motor.onWindowItemsSynced(9, client.slots, client.inventory, client.cursor, now);
    }

    private void reply(int index) {
        Map<String, String> action = client.sent.get(index);
        Map<String, String> attributes = new HashMap<>();
        attributes.put("muiServerSyncAck", "true");
        attributes.put("windowSequence", action.get("windowSequence"));
        attributes.put("actionReference", action.get("actionReference"));
        motor.onCustomProtocolUpdate("modularui", 9, client.slots, client.inventory, client.cursor, attributes, now);
    }

    private void load() {
        open();
        assertEquals(
            1,
            client.sent.size(),
            () -> state().terminalReasonCode()
                .orElse(state().summary()));
        assertEquals(
            "17",
            client.sent.get(0)
                .get("targetSlot"));
        assertEquals(
            "14",
            client.sent.get(0)
                .get("playerSlot"));
        client.slots.set(1, SlotSnapshot.occupied(17, RAW, 2));
        reply(0);
        tick();
        assertEquals(TaskState.RUNNING, state().state());
        assertEquals(1, client.sent.size());
        client.inventory.set(14, SlotSnapshot.empty(14));
        reply(0);
        tick();
        assertEquals(
            TaskState.WAITING,
            state().state(),
            () -> state().terminalReasonCode()
                .orElse(state().summary()));
        assertEquals(
            0,
            runtime.resourceLockManager()
                .activeLockCount());
    }

    private void run() {
        load();
        telemetry(true, true);
        client.slots.set(1, SlotSnapshot.empty(17));
        sync();
        tick();
        assertEquals(TaskState.WAITING, state().state());
        telemetry(false, true);
        tick();
        assertEquals(TaskState.WAITING, state().state());
        client.slots.set(0, SlotSnapshot.occupied(8, PRODUCT, 1));
        sync();
        tick();
        assertEquals(
            2,
            client.sent.size(),
            () -> state().terminalReasonCode()
                .orElse(state().summary()));
        assertEquals(
            "8",
            client.sent.get(1)
                .get("sourceSlot"));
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
        assertEquals(1, client.sent.size());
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
        assertEquals(1, client.sent.size());
        telemetry(false, true);
        tick();
        assertEquals(2, client.sent.size());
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
        client.window = 9;
        motor.onWindowOpen(new ContainerWindowEvent(9, TYPE, POS, now));
        client.slots.set(1, SlotSnapshot.empty(17));
        sync();
        tick();
        assertEquals(TaskState.WAITING, state().state());
        assertEquals(1, client.sent.size());
        telemetry(false, true);
        client.slots.set(0, SlotSnapshot.occupied(8, PRODUCT, 1));
        sync();
        tick();
        assertEquals(2, client.sent.size());
        assertEquals(
            "DIRECT_EXTRACT",
            client.sent.get(1)
                .get("operationDirection"));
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
        int dest = Integer.parseInt(
            client.sent.get(1)
                .get("playerSlot"));
        client.slots.set(0, SlotSnapshot.empty(8));
        client.inventory.set(dest, SlotSnapshot.occupied(dest, PRODUCT, 1));
        reply(0);
        tick();
        assertEquals(0, client.closes);
        reply(1);
        reply(1);
        tick();
        tick();
        assertEquals(
            TaskState.SUCCEEDED,
            state().state(),
            () -> state().terminalReasonCode()
                .orElse(state().summary()));
        assertEquals(1, client.closes);
        assertEquals(2, client.sent.size());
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
        assertEquals(1, client.sent.size());
    }

    @Test
    void disabledDuringWorkStopsTheOrder() {
        load();
        telemetry(true, true);
        tick();
        telemetry(false, false);
        tick();
        assertEquals(TaskState.FAILED, state().state());
        assertEquals(1, client.sent.size());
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
        assertEquals(1, client.sent.size());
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
            ContainerHookDecision.SUPPRESS_GUI_OPEN,
            motor.onWindowOpen(new ContainerWindowEvent(9, TYPE, pos, now)));
        sync();
        tick();
    }

    private int batch(BlockPos3 pos, int source, ItemKey product, int quantity) {
        int destination = confirmBatch(pos, source, product, quantity);
        tick();
        return destination;
    }

    private int confirmBatch(BlockPos3 pos, int source, ItemKey product, int quantity) {
        int index = client.sent.size() - 1;
        Map<String, String> insert = client.sent.get(index);
        assertEquals("DIRECT_INSERT", insert.get("operationDirection"));
        assertEquals(Integer.toString(source), insert.get("playerSlot"));
        SlotSnapshot input = client.inventory.get(source);
        client.slots.set(
            1,
            SlotSnapshot.occupied(
                17,
                input.itemKey()
                    .get(),
                input.count()));
        client.inventory.set(source, SlotSnapshot.empty(source));
        reply(index);
        tick();
        assertEquals(TaskState.WAITING, state().state(), () -> state().summary());
        telemetry(pos, true, true);
        client.slots.set(1, SlotSnapshot.empty(17));
        sync();
        tick();
        telemetry(pos, false, true);
        client.slots.set(0, SlotSnapshot.occupied(8, product, quantity));
        sync();
        tick();
        assertEquals(index + 2, client.sent.size(), () -> state().summary());
        Map<String, String> collect = client.sent.get(index + 1);
        assertEquals("DIRECT_EXTRACT", collect.get("operationDirection"));
        int destination = Integer.parseInt(collect.get("playerSlot"));
        client.slots.set(0, SlotSnapshot.empty(8));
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
        assertEquals(8, client.sent.size());
        assertEquals(
            8,
            client.sent.stream()
                .map(row -> row.get("actionReference"))
                .distinct()
                .count());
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
        assertEquals(2, client.sent.size());
        runtime.taskKernel()
            .resumeTask(task);
        tick();
        assertEquals(
            1,
            plugin.latestOrder()
                .get().completedBatches);
        assertEquals(0, client.closes);
        assertEquals(2, client.opens);
        assertEquals(2, client.sent.size());
        arrive(NEXT);
        batch(NEXT, destination, FINAL, 2);
        tick();
        assertEquals(TaskState.SUCCEEDED, state().state(), () -> state().summary());
        assertEquals(
            2,
            plugin.latestOrder()
                .get().received);
        assertEquals(4, client.sent.size());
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
        assertEquals(2, client.sent.size());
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
        assertEquals(2, client.sent.size());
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
        assertEquals(2, client.sent.size());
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
        assertEquals(2, client.sent.size());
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
        assertEquals(3, client.sent.size());
        reply(0);
        tick();
        assertEquals(3, client.sent.size());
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
        assertEquals(3, client.sent.size());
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

    private static final class MachineClient extends SimulatedClient {

        final List<Map<String, String>> sent = new ArrayList<>();
        boolean verified = true;
        boolean mapped = true;

        MachineClient() {
            verifiedWindow = true;
            slots = new ArrayList<>(Arrays.asList(SlotSnapshot.empty(8), SlotSnapshot.empty(17)));
            inventory = new ArrayList<>(inventory);
            inventory.set(14, APPROVED);
            inventory.set(7, SlotSnapshot.occupied(7, RAW, 2));
        }

        @Override
        public Optional<PhysicalBlockInfo> inspectBlock(DimensionId dimension, BlockPos3 position) {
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
            return window == 0 ? "" : SingleMachineFlowTest.TYPE;
        }

        @Override
        public boolean supportsProtocolAdapter(String adapter) {
            return verified && "modularui".equals(adapter);
        }

        @Override
        public Map<Integer, Integer> backingSlots(int id, TargetRef target) {
            if (!mapped) return emptyMap();
            Map<Integer, Integer> map = new HashMap<>();
            map.put(5, 17);
            map.put(6, 8);
            return map;
        }

        @Override
        public String sendCustomProtocolTransfer(String adapter, int id, TargetRef target, Map<String, String> params) {
            sent.add(new HashMap<>(params));
            return params.get("actionReference");
        }
    }
}
