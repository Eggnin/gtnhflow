package com.gtnhflow.bootstrap;

import static com.gtnhflow.bootstrap.SimulatedClient.CHEST;
import static com.gtnhflow.bootstrap.Stage1IntegrationTestHarness.OVERWORLD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.TelemetryPacketHook;
import com.gtnhflow.api.internal.probe.ActiveProbePort;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.api.publicapi.service.SessionLifecycleListener;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.DiagnosticsHealthListener;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.perception.SpatialAccessPolicy;
import com.gtnhflow.platform.perception.SpatialAccessPolicyCodec;
import com.gtnhflow.platform.perception.SpatialAccessRule;

final class ClientFieldSnapshotTest {

    private static final WorldKey PROFILE = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "fixture", "player");
    private final SimulatedClient client = new SimulatedClient();
    private long now = 10_000_000_000L;
    private final ClientPlatform.Clock clock = new ClientPlatform.Clock(() -> now);
    private ClientPlatform platform;
    private BlackBoxDiagnosticsSink sink;

    @BeforeEach
    void start(@TempDir Path logs) {
        sink = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(logs),
            new NioDiagnosticsFileSystem(),
            clock,
            DiagnosticsHealthListener.noop());
        platform = new ClientPlatform(clock, client, client, sink);
        platform.runtime.pluginLifecycleHost()
            .registerPlugin(new Stage1IntegrationTestHarness.MinimalPlugin(WindowTask.PLUGIN));
        platform.runtime.actionSupportPolicy()
            .registerPluginWhitelist(WindowTask.PLUGIN, request -> Optional.empty());
        SpatialAccessPolicy policy = new SpatialAccessPolicy(
            Collections.singletonList(
                SpatialAccessRule.allowBlock(
                    "test",
                    OVERWORLD,
                    CHEST,
                    null,
                    EnumSet.of(AccessCapability.OPEN, AccessCapability.VIEW, AccessCapability.EXTRACT))));
        platform.runtime.configService()
            .write(
                new ConfigSnapshot(
                    1,
                    ConfigScope.WORLD_PROFILE,
                    PROFILE,
                    SpatialAccessPolicyCodec.CONFIG_NAMESPACE,
                    SpatialAccessPolicyCodec.encodeEntries(policy)));
        platform.join(PROFILE, OVERWORLD, "JOIN");
    }

    @AfterEach
    void close() {
        platform.leave("END");
        sink.close();
    }

    private WindowTask submit(String name) {
        WindowTask task = new WindowTask(
            name,
            platform.perception.resolveTarget(OVERWORLD, CHEST, null)
                .get());
        task.sourceSlot = -1;
        platform.runtime.taskKernel()
            .submitTask(task);
        return task;
    }

    private void tick() {
        now += 50_000_000L;
        platform.tick();
    }

    private List<JsonObject> snapshots(TaskId id) throws IOException {
        assertTrue(sink.flush(3000));
        Path directory = Paths
            .get((id == null ? sink.activeLogDirectoryPath() : sink.taskArchiveDirectoryPath(id)).get());
        List<JsonObject> result = new ArrayList<>();
        try (Stream<Path> paths = Files.list(directory.resolve("snapshots"))) {
            for (Path file : (Iterable<Path>) paths::iterator) {
                try (InputStreamReader input = new InputStreamReader(
                    new GZIPInputStream(Files.newInputStream(file)),
                    StandardCharsets.UTF_8)) {
                    result.add(
                        new JsonParser().parse(input)
                            .getAsJsonObject());
                }
            }
        }
        return result;
    }

    private static JsonObject triggered(List<JsonObject> snapshots, String reason) {
        return snapshots.stream()
            .filter(
                s -> reason.equals(
                    s.get("triggerReason")
                        .getAsString()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Missing " + reason));
    }

    @Test
    void actualConsoleReceivesQueriesOnly() {
        assertSame(platform.runtime.readOnlyPerception(), platform.consolePerception);
        assertFalse(platform.consolePerception instanceof ActiveProbePort);
        assertFalse(platform.consolePerception instanceof TelemetryPacketHook);
        assertFalse(platform.consolePerception instanceof SessionLifecycleListener);
        platform.console.open(false);
        platform.tick(false);
        assertEquals(platform.consolePerception.currentSessionId(), platform.console.model().session);
    }

    @Test
    void confirmedWindowRejectedAtG06ProducesClientEvidenceBeforeSealing() throws Exception {
        client.verifiedWindow = true;
        TargetRef target = platform.perception.resolveTarget(OVERWORLD, CHEST, null)
            .get();
        WindowTask task = submit("bad-slot");
        tick();
        client.openChest(7, 17);
        assertEquals(
            ContainerHookDecision.SUPPRESS_GUI_OPEN,
            platform.motor.onWindowOpen(new ContainerWindowEvent(7, SimulatedClient.TYPE, CHEST, now)));
        tick();
        platform.motor.onWindowItemsSynced(client.window, client.slots, client.inventory, client.cursor, now);
        platform.perception.ingestAuthoritativeContainerSync(target, client.slots, Collections.emptyList());
        tick();
        tick();
        assertEquals(
            TaskState.FAILED,
            platform.runtime.taskKernel()
                .taskSnapshot(task.taskId())
                .get()
                .state());
        assertTrue(client.clicks.isEmpty());
        List<JsonObject> captures = snapshots(task.taskId());
        triggered(captures, "TASK_SUBMITTED");
        triggered(captures, "TASK_FAILED");
        JsonObject rejection = triggered(captures, "GATE_REJECT");
        assertEquals(
            task.taskId()
                .value(),
            rejection.get("taskId")
                .getAsString());
        assertEquals(
            "CLIENT_WORLD",
            rejection.getAsJsonObject("stamp")
                .get("telemetrySource")
                .getAsString());
        JsonObject pose = rejection.getAsJsonObject("playerState");
        assertEquals(
            36,
            pose.getAsJsonArray("mainInventorySlots")
                .size());
        assertEquals(
            4,
            pose.getAsJsonArray("armorSlots")
                .size());
        assertEquals(
            "EMPTY",
            pose.getAsJsonObject("cursorSlot")
                .get("presence")
                .getAsString());
        JsonObject window = rejection.getAsJsonObject("openWindowState");
        assertEquals(
            7,
            window.get("windowId")
                .getAsInt());
        assertEquals(
            task.taskId()
                .value(),
            window.getAsJsonObject("containerSessionId")
                .get("taskId")
                .getAsString());
        assertEquals(
            1,
            window.getAsJsonArray("windowSlots")
                .get(17)
                .getAsJsonObject()
                .get("count")
                .getAsInt());
        assertEquals(
            1,
            rejection.getAsJsonArray("knownInventories")
                .size());
        assertEquals(
            target.instanceVersion(),
            rejection.getAsJsonObject("targetRef")
                .get("instanceVersion")
                .getAsLong());
        assertEquals(
            "SOLID",
            rejection.getAsJsonObject("topology")
                .getAsJsonObject("nonAirCells")
                .get("2,64,0")
                .getAsString());
    }

    @Test
    void firstTaskFailureSurvivesAndStaleOrForeignThreadEventsCannotReadThePlayer() throws Exception {
        TaskId task = new TaskId("throw");
        platform.runtime.taskKernel()
            .submitTask(
                new Stage1IntegrationTestHarness.ScriptedTask(
                    task,
                    WindowTask.PLUGIN,
                    "fixture",
                    Collections.emptySet(),
                    view -> { throw new IllegalStateException("fixture"); }));
        tick();
        triggered(snapshots(task), "UNCAUGHT_ERROR");
        ClientDiagnostics bridge = platform.capture;
        SessionId session = platform.consolePerception.currentSessionId();
        int count = client.fieldCaptures;
        DiagnosticsEvent stale = DiagnosticsEvent
            .builder("stale", "test", DiagCategory.UNCAUGHT_ERROR, DiagSeverity.ERROR)
            .sessionId(new SessionId("old"))
            .dimensionId(OVERWORLD)
            .build();
        bridge.record(stale);
        DiagnosticsEvent error = DiagnosticsEvent
            .builder("current", "test", DiagCategory.UNCAUGHT_ERROR, DiagSeverity.ERROR)
            .sessionId(session)
            .dimensionId(OVERWORLD)
            .build();
        CompletableFuture.runAsync(() -> bridge.record(error))
            .get();
        assertEquals(count, client.fieldCaptures);
        bridge.record(error);
        assertEquals(count + 1, client.fieldCaptures);
        triggered(snapshots(null), "UNCAUGHT_ERROR");
    }

    @Test
    void captureFailureCannotPreventEmergencyCleanupOrLeakExceptionText() throws Exception {
        client.verifiedWindow = true;
        WindowTask task = submit("stop");
        tick();
        assertEquals(1, client.opens);
        client.failCapture = true;
        platform.emergencyStop();
        assertTrue(
            platform.runtime.taskKernel()
                .isEmergencyStopped());
        assertEquals(
            TaskState.CANCELLED,
            platform.runtime.taskKernel()
                .taskSnapshot(task.taskId())
                .get()
                .state());
        assertEquals(
            0,
            platform.runtime.resourceLockManager()
                .activeLockCount());
        assertTrue(client.clicks.isEmpty());
        assertTrue(sink.flush(3000));
        Path path = Paths.get(
            sink.activeLogDirectoryPath()
                .get())
            .resolve("timeline.jsonl");
        String log = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
        assertTrue(log.contains("FIELD_CAPTURE_FAILED"));
        assertFalse(log.contains("private-test-text"));
    }

    @Test
    void manualWindowsAreNotRecordedAsEmptyOrClaimedByANewTask() throws Exception {
        client.openChest(7, 3);
        WindowTask task = submit("manual-window");
        JsonObject capture = triggered(snapshots(task.taskId()), "TASK_SUBMITTED");
        assertTrue(capture.has("playerState"));
        assertFalse(capture.has("openWindowState"));
        assertTrue(client.clicks.isEmpty());
        assertEquals(0, client.closes);
    }

    @Test
    void openingPermissionAloneDoesNotExposeWindowContentsOnDenial() throws Exception {
        SpatialAccessPolicy openOnly = new SpatialAccessPolicy(
            Collections.singletonList(
                SpatialAccessRule.allowBlock("open", OVERWORLD, CHEST, null, EnumSet.of(AccessCapability.OPEN))));
        platform.runtime.configService()
            .write(
                new ConfigSnapshot(
                    1,
                    ConfigScope.WORLD_PROFILE,
                    PROFILE,
                    SpatialAccessPolicyCodec.CONFIG_NAMESPACE,
                    SpatialAccessPolicyCodec.encodeEntries(openOnly)));
        platform.join(PROFILE, OVERWORLD, "REJOIN");
        client.verifiedWindow = true;
        TargetRef target = platform.perception.resolveTarget(OVERWORLD, CHEST, null)
            .get();
        WindowTask task = submit("no-view");
        tick();
        client.openChest(7, 17);
        platform.motor.onWindowOpen(new ContainerWindowEvent(7, SimulatedClient.TYPE, CHEST, now));
        tick();
        platform.motor.onWindowItemsSynced(7, client.slots, client.inventory, client.cursor, now);
        platform.perception.ingestAuthoritativeContainerSync(target, client.slots, Collections.emptyList());
        tick();
        JsonObject rejection = triggered(snapshots(task.taskId()), "GATE_REJECT");
        assertTrue(rejection.has("playerState"));
        assertFalse(rejection.has("openWindowState"));
        assertFalse(rejection.has("knownInventories"));
        assertTrue(client.clicks.isEmpty());
    }

    @Test
    void repeatedRejectionsOnlyShareTopologyForTheSameTargetInstance() throws Exception {
        WindowTask first = submit("first");
        tick();
        tick();
        JsonObject original = triggered(snapshots(first.taskId()), "GATE_REJECT");
        WindowTask next = submit("second");
        tick();
        tick();
        JsonObject reused = triggered(snapshots(next.taskId()), "GATE_REJECT");
        assertTrue(
            reused.get("topologyThrottled")
                .getAsBoolean());
        assertEquals(original.get("snapshotId"), reused.get("reusedTopologySnapshotId"));
        assertTrue(reused.has("playerState"));
        client.instance++;
        platform.perception.notifyBlockChanged(OVERWORLD, CHEST);
        WindowTask replacement = submit("new-target");
        tick();
        tick();
        JsonObject fresh = triggered(snapshots(replacement.taskId()), "GATE_REJECT");
        assertTrue(fresh.has("topology"));
        assertFalse(
            fresh.get("topologyThrottled")
                .getAsBoolean());
        assertTrue(client.clicks.isEmpty());
        assertEquals(0, client.opens);
    }

    @Test
    void localSnapshotOnlyStoresTheDigestOfTaggedItems() throws Exception {
        ItemKey item = new ItemKey("test:tagged", 7, new NbtDigest("local-hash", "private-test-content"));
        client.cursor = SlotSnapshot.occupied(0, item, 1);
        WindowTask task = submit("local");
        JsonObject capture = triggered(snapshots(task.taskId()), "TASK_SUBMITTED");
        assertTrue(
            capture.toString()
                .contains("local-hash"));
        assertFalse(
            capture.toString()
                .contains("private-test-content"));
    }

    @Test
    void deferredCaptureResumesOnNextClientTickButNeverInAnotherSession() throws Exception {
        client.onCapture = () -> now += 6_000_000L;
        WindowTask task = submit("deferred");
        JsonObject start = triggered(snapshots(task.taskId()), "TASK_SUBMITTED");
        assertTrue(
            start.get("degradedSampling")
                .getAsBoolean());
        assertFalse(start.has("topology"));
        platform.tick(false);
        JsonObject extra = triggered(snapshots(task.taskId()), "TASK_SUBMITTED:DEFERRED_SUPPLEMENT");
        assertTrue(extra.has("topology"));
        assertEquals(
            start.get("snapshotId"),
            extra.getAsJsonObject("metadata")
                .get("primarySnapshotId"));
        submit("invalidated");
        int previous = client.fieldCaptures;
        platform.join(PROFILE, OVERWORLD, "REPLACED");
        platform.tick(false);
        assertEquals(previous, client.fieldCaptures);
        assertTrue(snapshots(null).isEmpty());
    }
}
