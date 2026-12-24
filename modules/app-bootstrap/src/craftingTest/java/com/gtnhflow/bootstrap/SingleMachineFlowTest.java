package com.gtnhflow.bootstrap;

import static java.util.Collections.emptyList;
import static java.util.Collections.emptyMap;
import static java.util.Collections.emptySet;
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
    private static final DimensionId DIM = new DimensionId(0);
    private static final String TYPE = SingleMachineProtocol.open()
        .get("expectedContainerType");
    private static final ItemKey RAW = new ItemKey("test:iron", 2);
    private static final ItemKey PRODUCT = new ItemKey("test:plate", 4);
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
                singletonList(
                    SpatialAccessRule.allowBlock("bench", DIM, POS, null, EnumSet.allOf(AccessCapability.class)))));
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
        plugin = new CraftingPlugin(
            new CraftingPlanner(singletonList(recipe)),
            2000,
            () -> profile,
            (model, observation) -> model == 27
                ? Optional.of(
                    new MachineCatalog.Model(MachineBinding.Role.SINGLE, capacity, 0, 0, new SolidSlots(5, 1, 6, 3, 4)))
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
        now += 1_000_000L;
        Map<String, String> fields = new HashMap<>();
        fields.put("isActiveSingleBlock", Boolean.toString(active));
        fields.put("isAllowedToWorkSingleBlock", Boolean.toString(enabled));
        if (extended) {
            fields.put("mWorks", enabled ? "0" : "1");
            fields.put("mActive", active ? "1" : "0");
            fields.put("mID", "27");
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
            .onTelemetryPacketReceived(new TelemetryPacketPayload(POS.x(), POS.y(), POS.z(), "test:tile", fields, now));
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
            if (!POS.equals(position)) return Optional.empty();
            return Optional.of(
                PhysicalBlockInfo.builder(POS)
                    .blockRegistryName("test:press")
                    .category(PhysicalBlockInfo.ContainerCategory.GT_SINGLEBLOCK)
                    .tileTypeId("test:tile")
                    .componentId(27)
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
