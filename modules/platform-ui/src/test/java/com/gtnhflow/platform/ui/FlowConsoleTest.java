package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.diagnostics.*;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.id.*;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.*;
import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.task.*;
import com.gtnhflow.api.publicapi.ui.*;

class FlowConsoleTest implements WorldPerception, TaskKernel, DiagnosticsSink, I18nService {
    private final DimensionId dimension = new DimensionId(0);
    private final BlockPos3 player = new BlockPos3(31, 64, -3);
    private final TaskId id = new TaskId("task");
    private final ResourceKey resource = new ResourceKey("test", dimension, "one");
    private final List<UnresolvedRestriction> restrictions = new ArrayList<>();
    private final List<DiagnosticsEvent> events = new ArrayList<>();
    private final List<Consumer<String>> workers = new ArrayList<>();
    private SessionId session = new SessionId("first");
    private SessionId sampleSession = session;
    private TaskSnapshot task;
    private boolean stopped;
    private boolean broken;
    private long now;
    private int samples;
    private boolean canView;
    private List<ContainerInventorySnapshot> inventories = Collections.emptyList();
    private int commands;
    private FlowConsole console;

    @BeforeEach
    void setup() {
        console = new FlowConsole(this, () -> activeTasks().forEach(item -> pauseTask(item.taskId(), "pauseAll")));
        console.bind(this, this, this, () -> 15, () -> now, () -> workers.add(console.feedbackReceiver()));
    }

    @Test
    void noSamplingInDrawOrClosedHudAndRejectsForeignEvidence() {
        console.tick();
        assertEquals(0, samples);
        console.open(false);
        assertEquals(ConsoleModel.Page.OVERVIEW, console.model().page);
        assertNull(console.model().topology);
        console.tick();
        assertEquals(0, samples);
        console.dispatch("page:DEVICES");
        console.tick();
        ConsoleModel before = console.model();
        assertNotNull(before.topology);
        console.dispatch("cell:3:-4");
        assertNull(ConsoleCommand.parse("above", now));
        assertEquals(3, console.model().dx);
        assertEquals(-4, console.model().dz);
        assertEquals(0, console.model().dy);
        assertEquals(0, before.dy);
        assertEquals(1, samples);
        sampleSession = new SessionId("other");
        console.tick();
        assertNull(console.model().topology);
        console.close();
        stopped = true;
        console.tick();
        assertTrue(console.model().stopped);
        assertEquals(2, samples);
        assertTrue(events.stream().allMatch(e -> e.category() == DiagCategory.UI_ACTION));
    }

    @Test
    void inventoryRowsRequireCurrentViewPermissionAndCannotCarryAcrossSessions() {
        console.open(false);
        TargetRef target = new TargetRef(session, dimension, player, null, 1, resource);
        ContainerInventorySnapshot visible = inventory(target, session, TelemetrySource.CONTAINER_SYNC);
        inventories = java.util.Arrays.asList(visible,
            inventory(target, new SessionId("foreign"), TelemetrySource.CLIENT_WORLD),
            inventory(target, session, TelemetrySource.FINDIT_HINT),
            inventory(new TargetRef(session, new DimensionId(1), player, null, 1, resource),
                session, TelemetrySource.CONTAINER_SYNC));
        console.tick();
        assertTrue(console.model().inventories.isEmpty());
        canView = true;
        console.tick();
        assertEquals(Collections.singletonList(visible), console.model().inventories);
        console.dispatch("page:STORAGE");
        console.tick();
        ConsoleModel drawn = console.model();
        assertThrows(UnsupportedOperationException.class, drawn.inventories::clear);
        console.dispatch("detail:1");
        assertEquals(1, console.model().detailPage);
        canView = false;
        console.tick();
        assertEquals(0, console.model().detailPage);
        console.dispatch("detail:1", drawn);
        assertTrue(console.model().inventories.isEmpty());
        assertEquals(0, console.model().detailPage);
        canView = true;
        session = new SessionId("second");
        console.sessionChanged();
        console.open(false);
        console.tick();
        assertTrue(console.model().inventories.isEmpty());
        assertEquals(0, samples);
    }

    private ContainerInventorySnapshot inventory(TargetRef target, SessionId owner, TelemetrySource source) {
        return new ContainerInventorySnapshot(target, new SnapshotStamp(owner, dimension, source, now, 15, 1),
            true, Collections.emptyList(), Collections.emptyList());
    }

    @Test
    void layoutIsClientLocalAndStaleInputCannotBypassLock() {
        console.open(false);
        assertEquals("alloy", console.model().theme.themeId());
        console.dispatch("split:left:31");
        assertEquals(31, console.model().layout.left);
        console.dispatch("fill");
        assertTrue(console.model().layout.filled);
        ConsoleModel stale = console.model();
        console.dispatch("lock");
        console.dispatch("split:left:40", stale);
        console.dispatch("split:left:40");
        console.dispatch("fill");
        assertTrue(console.model().layout.locked);
        assertTrue(console.model().layout.filled);
        assertEquals(31, console.model().layout.left);
        session = new SessionId("next");
        console.sessionChanged();
        console.open(false);
        assertTrue(console.model().layout.locked);
        console.dispatch("lock");
        console.dispatch("defaults");
        assertSame(PanelPreferences.DEFAULT, console.model().layout);
        assertNull(ConsoleCommand.parse("split:lower:99", 0));
        assertNull(ConsoleCommand.parse("split:unknown:30", 0));
        assertNull(ConsoleCommand.parse("palette:invalid", 0));
        assertTrue(events.stream().anyMatch(e -> "split".equals(e.reasonCode())));
    }

    @Test
    void overviewRowsRejectReplacedTaskOrUnresolvedActionAndRetiredControls() {
        restrictions.add(restriction("first"));
        task = snapshot(TaskState.RUNNING, 1);
        console.open(false);
        ConsoleModel old = console.model();
        task = snapshot(TaskState.RUNNING, 2);
        restrictions.set(0, restriction("new"));
        console.tick();
        console.dispatch("task:0", old);
        console.dispatch("review:0", old);
        assertEquals(ConsoleModel.Page.OVERVIEW, console.model().page);
        console.dispatch("cell:1:1");
        assertEquals(ConsoleModel.Page.OVERVIEW, console.model().page);
        assertEquals(0, console.model().dx);
        assertNull(ConsoleCommand.parse("links", now));
        assertNull(ConsoleCommand.parse("slice:1", now));
        console.dispatch("task:0");
        assertEquals(ConsoleModel.Page.TASKS, console.model().page);
        console.dispatch("page:OVERVIEW");
        console.dispatch("review:0");
        assertEquals(ConsoleModel.Page.RESTRICTIONS, console.model().page);
        assertEquals("", console.model().confirm);
    }

    @Test
    void identicalResourceWithDifferentActionCannotReuseConfirmation() {
        restrictions.add(restriction("a"));
        console.open(true);
        ConsoleModel first = console.model();
        assertThrows(UnsupportedOperationException.class, first.restrictions::clear);
        console.dispatch("clear");
        assertEquals("clear", console.model().confirm);
        restrictions.set(0, restriction("b"));
        console.dispatch("confirm");
        assertEquals(1, restrictions.size());
        console.dispatch("clear", first);
        assertEquals("", console.model().confirm);
        console.dispatch("clear");
        console.dispatch("confirm");
        assertTrue(restrictions.isEmpty());
        assertEquals(1, first.restrictions.size());
    }

    @Test
    void pausePreemptsDialogAndBrokenDiagnosticsAndSystemResetExpires() {
        task = snapshot(TaskState.RUNNING, 1);
        restrictions.add(restriction("a"));
        console.open(true);
        console.dispatch("clear");
        broken = true;
        console.dispatch("pauseAll");
        assertEquals(TaskState.PAUSED, task.state());
        assertFalse(stopped);
        assertFalse(console.model().health.canAcceptNewActions());
        console.dispatch("confirm");
        assertEquals(1, restrictions.size());
        broken = false;
        triggerEmergencyStop("system");
        console.tick();
        console.dispatch("reset");
        now += 30_000_000_000L;
        console.dispatch("confirm");
        assertTrue(stopped);
        console.dispatch("reset");
        console.dispatch("confirm");
        assertFalse(stopped);
    }

    @Test
    void escapePausesWithoutConfirmingAndCloseAloneDoesNotPause() {
        task = snapshot(TaskState.RUNNING, 1);
        console.open(false);
        console.dispatch("close");
        assertEquals(TaskState.RUNNING, task.state());
        restrictions.add(restriction("a"));
        console.open(true);
        console.dispatch("clear");
        console.dispatch("escape");
        assertEquals(TaskState.PAUSED, task.state());
        assertTrue(console.isOpen());
        assertEquals("", console.model().confirm);
        assertEquals(1, restrictions.size());
        assertFalse(stopped);
        console.dispatch("escape");
        assertFalse(console.isOpen());
        assertEquals(TaskState.PAUSED, task.state());
    }

    @Test
    void taskControlsBindGenerationAndRequireConfirmationForCancel() {
        task = snapshot(TaskState.RUNNING, 1);
        console.open(false);
        console.dispatch("page:TASKS");
        ConsoleModel old = console.model();
        task = snapshot(TaskState.RUNNING, 2);
        console.dispatch("pause", old);
        assertEquals(TaskState.RUNNING, task.state());
        console.dispatch("pause");
        assertEquals(TaskState.PAUSED, task.state());
        console.dispatch("resume");
        assertEquals(TaskState.RUNNING, task.state());
        console.dispatch("cancel");
        assertEquals("", console.model().confirm);
        console.dispatch("pause");
        console.dispatch("cancel");
        assertNotNull(task);
        console.dispatch("confirm");
        assertNull(task);
    }

    @Test
    void logResultsAndConfirmationsCannotCrossWorlds() {
        stopped = true;
        console.open(false);
        console.dispatch("logs");
        now += 2_000_000_000L;
        console.dispatch("logs");
        assertEquals(1, workers.size());
        console.dispatch("reset");
        session = new SessionId("second");
        console.dispatch("confirm");
        assertFalse(console.isOpen());
        assertTrue(stopped);
        console.open(false);
        console.dispatch("logs");
        workers.get(0).accept("old");
        console.tick();
        assertNotEquals("old", console.model().message);
        workers.get(1).accept("new");
        console.tick();
        assertEquals("new", console.model().message);
        console.dispatch("page:private-sample");
        for (DiagnosticsEvent event : events) {
            assertFalse(event.details().toString().contains("private-sample"));
            assertFalse(event.message().contains("private-sample"));
        }
    }

    @Test
    void pluginNamedResetCannotResetAndOldFrameCannotActivateReplacement() {
        assertNotSame(console, console.kit());
        assertNotSame(console, console.registry());
        stopped = true;
        UiEntryKey key = new UiEntryKey("sample", "page");
        UiSlotRegistration entry = new UiSlotRegistration(key, UiSlotKind.NAVIGATION, "title", 0,
            (kit, dispatcher) -> new UiViewHandle() {
                public UiEntryKey entryKey() { return key; }
                public UiPanelModel panel() {
                    return new UiPanelModel(AsyncRequestVersion.INITIAL, Collections.emptyList(),
                        Collections.singletonMap("reset", "test"));
                }
                public void onCommand(UiCommand command) { commands++; }
                public void onDispose() {}
            });
        console.register(entry);
        console.open(false);
        console.dispatch("entry:0");
        ConsoleModel before = console.model();
        console.dispatch("activate:0");
        assertEquals(1, commands);
        assertTrue(stopped);
        assertEquals("", console.model().confirm);
        console.unregister(key);
        console.register(entry);
        console.tick();
        console.dispatch("activate:0", before);
        assertEquals(1, commands);
        console.dispatch("theme");
        console.dispatch("hud");
        assertNotEquals(before.theme, console.model().theme);
        assertTrue(console.hudEnabled());
    }

    private UnresolvedRestriction restriction(String action) {
        return new UnresolvedRestriction(resource, id, new ActionId(action), "unknown", "1", "2", dimension, player, 0L);
    }

    private TaskSnapshot snapshot(TaskState state, long generation) {
        return new TaskSnapshot(id, new TaskGeneration(generation), "test", state, "", null, null, now);
    }

    public SessionId currentSessionId() { return session; }
    public DimensionId currentDimensionId() { return dimension; }
    public Optional<BlockPos3> playerPosition() { return Optional.of(player); }
    public Optional<SparseTopologySnapshot> latestTopology(DimensionId dim, BlockPos3 center, int radius) {
        assertEquals(dimension, dim);
        assertEquals(player, center);
        assertEquals(6, radius);
        samples++;
        SnapshotStamp stamp = new SnapshotStamp(sampleSession, dim, TelemetrySource.CLIENT_WORLD, now, 15, samples);
        return Optional.of(new SparseTopologySnapshot(stamp, center, center, null, null, true));
    }

    public List<UnresolvedRestriction> unresolvedRestrictions() { return restrictions; }
    public boolean reconcileAndClearRestriction(ResourceKey key, String note) {
        assertEquals(resource, key);
        restrictions.clear();
        return true;
    }
    public boolean isEmergencyStopped() { return stopped; }
    public void triggerEmergencyStop(String reason) { stopped = true; }
    public boolean resetEmergencyStop(String note) { stopped = false; return true; }
    public List<TaskSnapshot> activeTasks() {
        return task == null ? Collections.emptyList() : Collections.singletonList(task);
    }
    public Optional<TaskSnapshot> taskSnapshot(TaskId key) { return Optional.ofNullable(task); }
    public void pauseTask(TaskId key, String reason) { task = snapshot(TaskState.PAUSED, 3); }
    public void resumeTask(TaskId key) { task = snapshot(TaskState.RUNNING, 4); }
    public void cancelTask(TaskId key, String reason) { task = null; }

    public String activeLocale() { return "zh_CN"; }
    public String translate(String key, Object... args) { return key; }
    public boolean hasKey(String key) { return true; }
    public void record(DiagnosticsEvent event) {
        if (broken) throw new IllegalStateException();
        events.add(event);
    }
    public DiagnosticsHealthSnapshot health() {
        if (broken) throw new IllegalStateException();
        return new DiagnosticsHealthSnapshot(DiagnosticsHealthState.HEALTHY, 0, 100, 0, "");
    }

    public Optional<TargetRef> resolveTarget(DimensionId d, BlockPos3 p, String s) { throw new AssertionError(); }
    public Optional<ResourceKey> canonicalResourceKey(DimensionId d, BlockPos3 p) { throw new AssertionError(); }
    public Optional<TargetTelemetrySnapshot> latestTelemetry(TargetRef t) { throw new AssertionError(); }
    public Optional<ContainerInventorySnapshot> latestInventory(TargetRef t, TelemetrySource s) { throw new AssertionError(); }
    public List<ContainerInventorySnapshot> knownInventories(DimensionId d) {
        assertEquals(dimension, d);
        return inventories;
    }
    public SpatialAccessDecision evaluateSpatialAccess(TargetRef t, AccessCapability c) {
        assertEquals(AccessCapability.VIEW, c);
        assertEquals(session, t.sessionId());
        assertEquals(dimension, t.dimensionId());
        return new SpatialAccessDecision(c, canView, "", "test");
    }
    public boolean isAdapterAvailable(String id) { throw new AssertionError(); }
    public TaskSnapshot submitTask(FlowTask task) { throw new AssertionError(); }
    public GateDecision previewGates(ActionRequest r, List<GateCheck> c) { throw new AssertionError(); }
    public void openWorldSession(SessionId s, DimensionId d, long t) { throw new AssertionError(); }
    public void closeWorldSession(SessionId s, String r, long t) { throw new AssertionError(); }
    public void openTaskArchive(TaskId k, SessionId s, String p, String name, long t) { throw new AssertionError(); }
    public void closeTaskArchive(TaskId k, TaskState s, String c, String m, long t) { throw new AssertionError(); }
    public void submitSnapshot(FieldSnapshotRequest request) { throw new AssertionError(); }
    public boolean reserveBudget(ActionId a, int count) { throw new AssertionError(); }
    public void releaseUnusedReservation(ActionId a) { throw new AssertionError(); }
    public Optional<String> activeLogDirectoryPath() { throw new AssertionError(); }
    public Optional<String> taskArchiveDirectoryPath(TaskId k) { throw new AssertionError(); }
}
