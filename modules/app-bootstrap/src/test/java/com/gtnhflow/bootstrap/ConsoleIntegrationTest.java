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

import com.google.gson.JsonObject;
import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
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
import com.gtnhflow.api.publicapi.ui.UiCommand;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiPanelModel;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.api.publicapi.ui.UiViewHandle;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.DiagnosticsHealthListener;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.mixins.ContainerWindowBridge;
import com.gtnhflow.platform.motor.MotorPlayerController.SimulatedInput;
import com.gtnhflow.platform.perception.SpatialAccessPolicy;
import com.gtnhflow.platform.perception.SpatialAccessPolicyCodec;
import com.gtnhflow.platform.perception.SpatialAccessRule;
import com.gtnhflow.platform.ui.ConsoleModel;
import com.gtnhflow.platform.ui.ConsoleRenderer;
import com.gtnhflow.platform.ui.FlowConsole;
import com.gtnhflow.platform.ui.PanelCanvas;

/** Console through the production client assembly. Only the game and server replies are simulated. */
final class ConsoleIntegrationTest {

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
    private FlowConsole console;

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
        console = platform.console;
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
            platform.tick(!console.isOpen());
        }
    }

    private static final class Screen implements PanelCanvas {

        final ConsoleRenderer renderer = new ConsoleRenderer();
        final StringBuilder visible = new StringBuilder();
        final List<int[]> positions = new ArrayList<>();

        Screen(ConsoleModel model) {
            renderer.draw(this, model, 900, 560, -1, -1);
        }

        @Override
        public void fill(int x, int y, int width, int height, int argb) {}

        @Override
        public void text(String value, int x, int y, int argb) {
            visible.append(value);
            // Hit test after draw so a modal can remove the controls underneath it.
            positions.add(new int[] { x + width(value) / 2, y + lineHeight() / 2 });
        }

        @Override
        public int width(String value) {
            return value.length() * 6;
        }

        @Override
        public int lineHeight() {
            return 9;
        }
    }

    private void click(String action) {
        ConsoleModel drawn = console.model();
        Screen screen = new Screen(drawn);
        for (int[] point : screen.positions) {
            String hit = screen.renderer.hit(point[0], point[1]);
            if (action.equals(hit)) {
                console.dispatch(hit, drawn);
                return;
            }
        }
        throw new AssertionError("Missing button " + action + " on " + screen.visible);
    }

    private void assertUiAction(String action) throws IOException {
        assertTrue(diagnostics.flush(3000));
        Path log = Paths.get(
            diagnostics.activeLogDirectoryPath()
                .get())
            .resolve("timeline.jsonl");
        for (JsonObject event : Stage1IntegrationTestHarness.readJsonLines(log)) {
            if ("UI_ACTION".equals(
                event.get("category")
                    .getAsString())
                && action.equals(
                    event.get("reasonCode")
                        .getAsString())) {
                assertEquals(
                    action,
                    event.getAsJsonObject("details")
                        .get("control")
                        .getAsString());
                return;
            }
        }
        throw new AssertionError("Missing UI_ACTION " + action);
    }

    @Test
    void zeroPluginsCanPauseAndRecoverFromSystemStopWithoutSendingActions() throws IOException {
        session.observe(world, player, 0, () -> PROFILE);
        console.open(false);
        assertTrue(
            platform.runtime.pluginLifecycleHost()
                .registeredPluginIds()
                .isEmpty());
        assertTrue(console.model().entries.isEmpty());
        click("page:MAP");
        ticks(1);
        console.dispatch("cell:2:0");
        assertEquals(ConsoleModel.Page.MAP, console.model().page);
        assertEquals(game.playerFeet(), console.model().player);
        assertEquals(2, console.model().dx);
        click("page:DIAGNOSTICS");
        assertTrue(console.model().health.canAcceptNewActions());
        click("pauseAll");
        assertFalse(kernel.isEmergencyStopped());
        platform.emergencyStop();
        ticks(1);
        assertTrue(kernel.isEmergencyStopped());
        click("reset");
        assertTrue(kernel.isEmergencyStopped());
        click("confirm");
        assertFalse(kernel.isEmergencyStopped());
        assertEquals(0, game.opens);
        assertTrue(game.clicks.isEmpty());
        assertUiAction("pauseAll");
    }

    @Test
    void fourSlotsRouteOnlyTheirOwnCommandsAndDisposeEvenAfterAnException() throws IOException {
        session.observe(world, player, 0, () -> PROFILE);
        Panels plugin = new Panels();
        platform.runtime.pluginLifecycleHost()
            .registerPlugin(plugin);
        console.open(false);
        assertEquals(4, console.model().entries.size());
        for (UiSlotKind kind : UiSlotKind.values()) {
            assertEquals(
                1,
                console.registry()
                    .entries(kind)
                    .size());
        }
        for (int i = 0; i < 4; i++) {
            UiSlotKind kind = console.model().entries.get(i).kind;
            if (kind == UiSlotKind.STATUS_HUD) click("page:OVERVIEW");
            if (kind == UiSlotKind.SETTINGS) click("page:SETTINGS");
            click("entry:" + i);
            assertEquals(ConsoleModel.Page.PLUGINS, console.model().page);
            assertEquals(i, console.model().index);
            UiEntryKey key = console.model().entries.get(i).key;
            click("activate:0");
            assertEquals(
                key,
                plugin.commands.get(i)
                    .sourceEntry());
            assertEquals(
                "stop",
                plugin.commands.get(i)
                    .commandId());
            assertFalse(kernel.isEmergencyStopped());
        }
        assertEquals(
            Collections.singletonList(new UiEntryKey(plugin.pluginId(), UiSlotKind.SETTINGS.name())),
            plugin.disposed);
        ConsoleModel drawn = console.model();
        assertTrue(
            platform.runtime.pluginLifecycleHost()
                .unregisterPlugin(plugin.pluginId()));
        assertEquals(4, plugin.disposed.size());
        for (UiSlotKind kind : UiSlotKind.values()) {
            assertTrue(
                console.registry()
                    .entries(kind)
                    .isEmpty());
            assertTrue(plugin.disposed.contains(new UiEntryKey(plugin.pluginId(), kind.name())));
        }
        console.dispatch("activate:0", drawn);
        assertTrue(console.model().entries.isEmpty());
        assertEquals(4, plugin.commands.size());
        assertUiAction("activate");
        assertUiAction("slot_command_failed");
        assertUiAction("rejected");
    }

    private static final class Panels implements FlowPlugin {

        final List<UiEntryKey> disposed = new ArrayList<>();
        final List<UiCommand> commands = new ArrayList<>();

        @Override
        public String pluginId() {
            return "console-test";
        }

        @Override
        public String displayNameKey() {
            return "test";
        }

        @Override
        public void onDisable() {}

        @Override
        public void onEnable(FlowPluginContext context) {
            for (UiSlotKind kind : UiSlotKind.values()) {
                UiEntryKey key = new UiEntryKey(pluginId(), kind.name());
                context.uiSlotRegistry()
                    .register(
                        new UiSlotRegistration(key, kind, kind.name(), 0, (kit, dispatcher) -> new UiViewHandle() {

                            @Override
                            public UiEntryKey entryKey() {
                                return key;
                            }

                            @Override
                            public UiPanelModel panel() {
                                // Same ID as the host's emergency command. The slot must only call its own handler.
                                return new UiPanelModel(
                                    AsyncRequestVersion.INITIAL,
                                    Collections.singletonList(kind.name()),
                                    Collections.singletonMap("stop", "测试"));
                            }

                            @Override
                            public void onCommand(UiCommand command) {
                                commands.add(command);
                                if (kind == UiSlotKind.SETTINGS)
                                    throw new IllegalStateException("test command failure");
                            }

                            @Override
                            public void onDispose() {
                                disposed.add(key);
                            }
                        }));
            }
        }
    }

    @Test
    void panelKeepsQueuedTaskIntactUntilTheTickAfterClose() {
        start();
        game.verifiedWindow = true;
        console.open(false);
        WindowTask task = new WindowTask("queued", target(CHEST));
        kernel.submitTask(task);
        ticks(4);
        click("page:TASKS");
        assertEquals(
            task.taskId(),
            console.model().tasks.get(0)
                .taskId());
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
        click("close");
        assertFalse(console.isOpen());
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
        console.open(false);
        console.dispatch("escape");
        assertFalse(console.isOpen());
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
        console.open(false);
        click("page:TASKS");
        click("resume");
        click("close");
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
    void pauseAllRevokesRealLeaseAndReleasesInputBeforeTheNextTick() throws IOException {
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
        console.open(false);
        click("page:TASKS");
        click("pause");
        assertEquals(
            TaskState.PAUSED,
            kernel.taskSnapshot(id)
                .get()
                .state());
        click("resume");
        click("close");
        for (int i = 0; i < 16 && !game.inputs.contains(SimulatedInput.MOVE_FORWARD); i++) ticks(1);
        assertTrue(game.inputs.contains(SimulatedInput.MOVE_FORWARD));
        assertEquals(
            1,
            platform.runtime.runtimePermitIssuer()
                .activeLeaseCount());
        console.open(false);
        click("pauseAll");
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
        assertFalse(console.model().stopped);
        assertUiAction("pauseAll");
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
        console.open(false);
        click("page:TASKS");
        assertEquals(
            task.taskId(),
            console.model().tasks.get(0)
                .taskId());
        return task;
    }

    private void receipt() {
        ContainerWindowBridge
            .onConfirmTransaction(new S32PacketConfirmTransaction(game.window, game.transaction, true), now);
        ticks(3);
    }

    @Test
    void aRunningTaskCannotBeCancelledByAnUnrelatedCommand() {
        WindowTask task = pendingTransfer();
        console.dispatch("cancel");
        assertEquals("", console.model().confirm);
        click("close");
        receipt();
        assertEquals(
            TaskState.SUCCEEDED,
            kernel.taskSnapshot(task.taskId())
                .get()
                .state());
        assertEquals(1, game.closes);
        assertEquals(Collections.singletonList(26), game.clicks);
        assertTrue(console.model().restrictions.isEmpty());
    }

    @Test
    void confirmedCancellationRejectsLateReceiptAndOnlyBlocksTheAffectedTarget() throws IOException {
        WindowTask task = pendingTransfer();
        click("pause");
        click("cancel");
        assertEquals("cancel", console.model().confirm);
        click("back");
        click("cancel");
        click("confirm");
        click("close");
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
        assertUiAction("cancel");
    }

    @Test
    void timeoutRequiresFreshExplicitReviewEvenWhenReturningToTheSameWorld() throws IOException {
        WindowTask task = pendingTransfer();
        click("close");
        ticks(42);
        assertEquals(
            TaskState.RECONCILING,
            kernel.taskSnapshot(task.taskId())
                .get()
                .state());
        console.open(false);
        click("page:RESTRICTIONS");
        assertEquals(1, console.model().restrictions.size());
        UnresolvedRestriction restriction = console.model().restrictions.get(0);
        assertEquals(CHEST, restriction.location());
        assertEquals(target(CHEST).resourceKey(), restriction.resourceKey());
        assertTrue(
            restriction.expectedSummary()
                .contains("CONTAINER_CLICK"));
        assertFalse(
            restriction.observedSummary()
                .isEmpty());
        String visible = new Screen(console.model()).visible.toString()
            .replace(" ", "");
        assertTrue(visible.contains("维度0X2Y64Z0"), visible);
        assertTrue(
            visible.contains(
                "预期" + restriction.expectedSummary()
                    .replace(" ", "")),
            visible);
        assertTrue(
            visible.contains(
                "实测" + restriction.observedSummary()
                    .replace(" ", "")),
            visible);
        click("clear");
        ConsoleModel stale = console.model();
        assertEquals("clear", stale.confirm);
        assertEquals(Collections.singletonList(restriction), kernel.unresolvedRestrictions());
        session.observe(new Object(), player, 0, () -> new WorldKey(WorldKey.Mode.SINGLEPLAYER, "elsewhere", "player"));
        assertFalse(console.isOpen());
        assertTrue(
            kernel.unresolvedRestrictions()
                .isEmpty());
        session.observe(world, player, 0, () -> PROFILE);
        console.open(true);
        assertNotEquals(stale.session, console.model().session);
        assertEquals(Collections.singletonList(restriction), console.model().restrictions);
        click("clear");
        console.dispatch("confirm", stale);
        assertEquals(Collections.singletonList(restriction), kernel.unresolvedRestrictions());
        click("clear");
        click("confirm");
        assertTrue(
            kernel.unresolvedRestrictions()
                .isEmpty());
        assertTrue(console.model().restrictions.isEmpty());
        assertEquals(Collections.singletonList(26), game.clicks);
        assertUiAction("rejected");
        assertUiAction("confirm");
    }
}
