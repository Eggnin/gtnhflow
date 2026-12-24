package com.gtnhflow.bootstrap;

import static com.gtnhflow.bootstrap.SimulatedClient.CHEST;
import static com.gtnhflow.bootstrap.SimulatedClient.OTHER;
import static com.gtnhflow.bootstrap.Stage1IntegrationTestHarness.OVERWORLD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

import net.minecraft.network.play.server.S32PacketConfirmTransaction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.input.Keyboard;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.api.publicapi.task.FlowPlugin;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.DiagnosticsHealthListener;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.mixins.ContainerWindowBridge;
import com.gtnhflow.platform.motor.MotorPlayerController.SimulatedInput;
import com.gtnhflow.platform.perception.SpatialAccessPolicy;
import com.gtnhflow.platform.perception.SpatialAccessPolicyCodec;
import com.gtnhflow.platform.perception.SpatialAccessRule;

/** Production assembly without any screen. Only the game and server replies are simulated. */
final class ClientLifecycleIntegrationTest {

    private static final WorldKey PROFILE = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "save-1", "player");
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

    private void start() {
        EnumSet<AccessCapability> allowed = EnumSet
            .of(AccessCapability.OPEN, AccessCapability.EXTRACT, AccessCapability.VIEW);
        SpatialAccessPolicy policy = new SpatialAccessPolicy(
            Arrays.asList(
                SpatialAccessRule.allowBlock("first", OVERWORLD, CHEST, null, allowed),
                SpatialAccessRule.allowBlock("second", OVERWORLD, OTHER, null, allowed)));
        platform.runtime.configService()
            .write(
                new ConfigSnapshot(
                    1,
                    ConfigScope.WORLD_PROFILE,
                    PROFILE,
                    SpatialAccessPolicyCodec.CONFIG_NAMESPACE,
                    SpatialAccessPolicyCodec.encodeEntries(policy)));
        platform.runtime.pluginLifecycleHost()
            .registerPlugin(new Stage1IntegrationTestHarness.MinimalPlugin(WindowTask.PLUGIN));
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

    private void escape() {
        assertTrue(platform.observeKey(Keyboard.KEY_ESCAPE, true));
        assertFalse(platform.observeKey(Keyboard.KEY_ESCAPE, true));
        assertFalse(platform.observeKey(Keyboard.KEY_ESCAPE, false));
    }

    @Test
    void zeroPluginsCanPauseAndRecoverFromSystemStopWithoutSendingActions() {
        session.observe(world, player, 0, () -> PROFILE);
        assertTrue(
            platform.runtime.pluginLifecycleHost()
                .registeredPluginIds()
                .isEmpty());
        for (UiSlotKind kind : UiSlotKind.values()) assertTrue(
            platform.ui.registry()
                .entries(kind)
                .isEmpty());
        ticks(1);
        assertTrue(
            diagnostics.health()
                .canAcceptNewActions());
        escape();
        assertFalse(kernel.isEmergencyStopped());
        platform.emergencyStop();
        ticks(1);
        assertTrue(kernel.isEmergencyStopped());
        assertTrue(kernel.resetEmergencyStop("test reset"));
        assertFalse(kernel.isEmergencyStopped());
        assertEquals(0, game.opens);
        assertTrue(game.clicks.isEmpty());
    }

    @Test
    void fourSlotsStayRegisteredWithoutCreatingViewsAcrossTicksAndSessions() {
        session.observe(world, player, 0, () -> PROFILE);
        FlowPlugin plugin = new FlowPlugin() {

            public String pluginId() {
                return "slots-test";
            }

            public String displayNameKey() {
                return "test";
            }

            public void onDisable() {}

            public void onEnable(FlowPluginContext context) {
                for (UiSlotKind kind : UiSlotKind.values()) {
                    UiEntryKey key = new UiEntryKey(pluginId(), kind.name());
                    context.uiSlotRegistry()
                        .register(
                            new UiSlotRegistration(
                                key,
                                kind,
                                kind.name(),
                                0,
                                (kit, dispatcher) -> { throw new AssertionError("Unexpected view creation"); }));
                }
            }
        };
        platform.runtime.pluginLifecycleHost()
            .registerPlugin(plugin);
        for (UiSlotKind kind : UiSlotKind.values()) {
            assertEquals(
                1,
                platform.ui.registry()
                    .entries(kind)
                    .size());
        }
        ticks(5);
        session.observe(world, new Object(), 1, () -> PROFILE);
        ticks(5);
        assertTrue(
            platform.runtime.pluginLifecycleHost()
                .unregisterPlugin(plugin.pluginId()));
        for (UiSlotKind kind : UiSlotKind.values()) assertTrue(
            platform.ui.registry()
                .entries(kind)
                .isEmpty());
        assertTrue(game.clicks.isEmpty());
        assertEquals(0, game.opens);
    }

    @Test
    void foregroundScreenKeepsQueuedTaskIntactUntilDispatchIsAllowed() {
        start();
        game.verifiedWindow = true;
        WindowTask task = new WindowTask("queued", target(CHEST));
        kernel.submitTask(task);
        for (int i = 0; i < 4; i++) platform.tick(false);
        assertEquals(
            TaskState.QUEUED,
            kernel.taskSnapshot(task.taskId())
                .get()
                .state());
        assertEquals(
            0,
            platform.runtime.resourceLockManager()
                .activeLockCount());
        assertEquals(0, game.opens);
        ticks(1);
        assertEquals(1, game.opens);
        assertEquals(
            1,
            platform.runtime.resourceLockManager()
                .activeLockCount());
    }

    @Test
    void escapePreservesAllQueuedTasksUntilIndividualManualResume() {
        start();
        TaskId first = new TaskId("first");
        TaskId second = new TaskId("second");
        for (TaskId id : Arrays.asList(first, second)) {
            kernel.submitTask(
                new Stage1IntegrationTestHarness.ScriptedTask(
                    id,
                    WindowTask.PLUGIN,
                    "queue",
                    Collections.emptySet(),
                    view -> Optional.empty()));
        }
        escape();
        ticks(2);
        assertEquals(
            TaskState.PAUSED,
            kernel.taskSnapshot(first)
                .get()
                .state());
        assertEquals(
            TaskState.PAUSED,
            kernel.taskSnapshot(second)
                .get()
                .state());
        kernel.resumeTask(first);
        ticks(1);
        assertEquals(
            TaskState.SUCCEEDED,
            kernel.taskSnapshot(first)
                .get()
                .state());
        assertEquals(
            TaskState.PAUSED,
            kernel.taskSnapshot(second)
                .get()
                .state());
        assertFalse(kernel.isEmergencyStopped());
    }

    @Test
    void pauseAllRevokesRealLeaseAndReleasesInputBeforeTheNextTick() {
        game.playerX = -12.5;
        start();
        TargetRef target = target(CHEST);
        TaskId id = new TaskId("lease");
        kernel.submitTask(
            new Stage1IntegrationTestHarness.ScriptedTask(
                id,
                WindowTask.PLUGIN,
                "lease",
                Collections.singleton(target.resourceKey()),
                view -> Optional.of(
                    Stage1IntegrationTestHarness.request(
                        "move-" + view.generation()
                            .value(),
                        id,
                        view.generation(),
                        "move",
                        WindowTask.PLUGIN,
                        ActionKind.MOVE_TO_TARGET,
                        target,
                        AccessCapability.VIEW,
                        EvidenceRequirement.NONE,
                        Collections.emptyMap()))));
        escape();
        assertEquals(
            TaskState.PAUSED,
            kernel.taskSnapshot(id)
                .get()
                .state());
        kernel.resumeTask(id);
        for (int i = 0; i < 16 && !game.inputs.contains(SimulatedInput.MOVE_FORWARD); i++) ticks(1);
        assertTrue(game.inputs.contains(SimulatedInput.MOVE_FORWARD));
        assertEquals(
            1,
            platform.runtime.runtimePermitIssuer()
                .activeLeaseCount());
        escape();
        assertTrue(game.inputs.isEmpty());
        assertEquals(
            0,
            platform.runtime.runtimePermitIssuer()
                .activeLeaseCount());
        assertEquals(
            0,
            platform.runtime.resourceLockManager()
                .activeLockCount());
        assertEquals(
            TaskState.PAUSED,
            kernel.taskSnapshot(id)
                .get()
                .state());
        assertFalse(kernel.isEmergencyStopped());
    }

    private WindowTask pendingTransfer() {
        start();
        game.verifiedWindow = true;
        TargetRef chest = target(CHEST);
        WindowTask task = new WindowTask("transfer", chest);
        task.shift = true;
        task.sourceSlot = 26;
        kernel.submitTask(task);
        ticks(1);
        assertEquals(1, game.opens);
        game.openChest(7, task.sourceSlot);
        assertEquals(
            ContainerHookDecision.SUPPRESS_GUI_OPEN,
            platform.motor.onWindowOpen(new ContainerWindowEvent(game.window, SimulatedClient.TYPE, CHEST, now)));
        ticks(1);
        assertTrue(game.clicks.isEmpty());
        platform.motor.onWindowItemsSynced(game.window, game.slots, game.inventory, game.cursor, now);
        assertTrue(
            platform.perception.ingestAuthoritativeContainerSync(chest, game.slots, Collections.emptyList())
                .isPresent());
        ticks(1);
        assertEquals(Collections.singletonList(26), game.clicks);
        assertTrue(
            kernel.taskSnapshot(task.taskId())
                .isPresent());
        return task;
    }

    private void receipt() {
        ContainerWindowBridge
            .onConfirmTransaction(new S32PacketConfirmTransaction(game.window, game.transaction, true), now);
        ticks(3);
    }

    @Test
    void ordinaryInputCannotCancelAPendingTransfer() {
        WindowTask task = pendingTransfer();
        assertFalse(platform.observeKey(Keyboard.KEY_G, true));
        assertFalse(platform.observeKey(Keyboard.KEY_R, true));
        platform.cameraMotion(4, -8);
        receipt();
        assertEquals(
            TaskState.SUCCEEDED,
            kernel.taskSnapshot(task.taskId())
                .get()
                .state());
        assertEquals(1, game.closes);
        assertEquals(Collections.singletonList(26), game.clicks);
        assertTrue(
            kernel.unresolvedRestrictions()
                .isEmpty());
    }

    @Test
    void confirmedCancellationRejectsLateReceiptAndOnlyBlocksTheAffectedTarget() throws IOException {
        WindowTask task = pendingTransfer();
        escape();
        kernel.cancelTask(task.taskId(), "test confirmed cancellation");
        assertEquals(
            TaskState.CANCELLED,
            kernel.taskSnapshot(task.taskId())
                .get()
                .state());
        receipt();
        assertEquals(
            TaskState.CANCELLED,
            kernel.taskSnapshot(task.taskId())
                .get()
                .state());
        assertEquals(Collections.singletonList(26), game.clicks);
        assertEquals(0, game.closes);
        assertEquals(
            0,
            platform.runtime.resourceLockManager()
                .activeLockCount());
        assertEquals(
            1,
            kernel.unresolvedRestrictions()
                .size());
        assertEquals(
            target(CHEST).resourceKey(),
            kernel.unresolvedRestrictions()
                .get(0)
                .resourceKey());
        game.window = 0;
        WindowTask blocked = new WindowTask("blocked", target(CHEST));
        kernel.submitTask(blocked);
        ticks(2);
        assertEquals(1, game.opens);
        assertTrue(diagnostics.flush(3000));
        Path archive = Paths.get(
            diagnostics.taskArchiveDirectoryPath(blocked.taskId())
                .get());
        assertTrue(
            Stage1IntegrationTestHarness.readJsonLines(archive.resolve("timeline.jsonl"))
                .stream()
                .anyMatch(
                    event -> "GATE_REJECT".equals(
                        event.get("category")
                            .getAsString())
                        && "UNRESOLVED_EFFECT".equals(
                            event.get("reasonCode")
                                .getAsString())
                        && "G03".equals(
                            event.getAsJsonObject("details")
                                .get("gateId")
                                .getAsString())));
        kernel.submitTask(new WindowTask("independent", target(OTHER)));
        ticks(1);
        assertEquals(2, game.opens);
        assertEquals(
            1,
            kernel.unresolvedRestrictions()
                .size());
    }

    @Test
    void timeoutRequiresFreshExplicitReviewEvenWhenReturningToTheSameWorld() {
        WindowTask task = pendingTransfer();
        ticks(42);
        assertEquals(
            TaskState.RECONCILING,
            kernel.taskSnapshot(task.taskId())
                .get()
                .state());
        assertEquals(
            1,
            kernel.unresolvedRestrictions()
                .size());
        UnresolvedRestriction restriction = kernel.unresolvedRestrictions()
            .get(0);
        assertEquals(CHEST, restriction.location());
        assertEquals(target(CHEST).resourceKey(), restriction.resourceKey());
        assertTrue(
            restriction.expectedSummary()
                .contains("CONTAINER_CLICK"));
        assertFalse(
            restriction.observedSummary()
                .isEmpty());
        Object previous = platform.perception.currentSessionId();
        assertEquals(Collections.singletonList(restriction), kernel.unresolvedRestrictions());
        session.observe(new Object(), player, 0, () -> new WorldKey(WorldKey.Mode.SINGLEPLAYER, "elsewhere", "player"));
        assertTrue(
            kernel.unresolvedRestrictions()
                .isEmpty());
        session.observe(world, player, 0, () -> PROFILE);
        assertNotEquals(previous, platform.perception.currentSessionId());
        assertEquals(Collections.singletonList(restriction), kernel.unresolvedRestrictions());
        assertTrue(kernel.reconcileAndClearRestriction(restriction.resourceKey(), "test manual review"));
        assertTrue(
            kernel.unresolvedRestrictions()
                .isEmpty());
        assertEquals(Collections.singletonList(26), game.clicks);
    }
}
