package com.gtnhflow.platform.diagnostics;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonObject;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Acceptance tests for D02:
 * <ul>
 *   <li>10 consecutive same-target {@code GATE_REJECT} triggers within 5 s reuse topology snapshot
 *       without overflowing queue, while recording all 10 events losslessly.</li>
 *   <li>Exceeding 5 ms main-thread soft budget degrades to immediate core enqueue + deferred
 *       multi-frame peripheral topology sampling, logging exact duration without failing the sink.</li>
 *   <li>Player-triggered multi-frame full-loaded-chunk export splits work across ticks and writes
 *       compressed {@code .json.gz} snapshots asynchronously with ZERO main-thread disk IO.</li>
 * </ul>
 */
final class DiagnosticsD02SnapshotBudgetThrottleTest {

    @TempDir
    Path tempDir;

    @Test
    void tenSameTargetRejectsWithinFiveSecondsReuseTopologyAndStayHealthy() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(
            1_766_535_000_000L, 10_000_000_000L);
        ThreadRecordingFileSystem fs = new ThreadRecordingFileSystem(new NioDiagnosticsFileSystem());
        String callerThreadName = Thread.currentThread().getName();

        DiagnosticsConfig config = DiagnosticsConfig.builder(tempDir)
            .targetRejectThrottleMs(5_000L)
            .queueCapacityEvents(128)
            .highWatermarkEvents(96)
            .lowWatermarkEvents(48)
            .build();

        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            config, fs, clock, DiagnosticsHealthListener.noop())) {

            SessionId sessionId = new SessionId("sess-d02-throttle");
            TargetRef target = DiagnosticsTestSupport.sampleTarget(sessionId, 100, 64, 200);
            sink.openWorldSession(sessionId, new DimensionId(0), clock.epochMillis());

            for (int i = 1; i <= 10; i++) {
                clock.advanceMillis(400L); // 10 attempts spanning 4.0s (< 5.0s window)
                SnapshotStamp stamp = DiagnosticsTestSupport.sampleStamp(sessionId, clock.monotonicNanos(), i);

                sink.record(DiagnosticsEvent.builder(
                    "reject-evt-" + i,
                    "platform-runtime",
                    DiagCategory.GATE_REJECT,
                    DiagSeverity.WARN)
                    .epochMillis(clock.epochMillis())
                    .monotonicNanos(clock.monotonicNanos())
                    .clientTick(i)
                    .sessionId(sessionId)
                    .reasonCode("G05_TARGET_OBSTRUCTED")
                    .message("重复目标门禁拒绝 #" + i)
                    .build());

                FieldSnapshotRequest req = FieldSnapshotRequest.builder(
                    "snap-" + i, stamp, "GATE_REJECT:G05_TARGET_OBSTRUCTED")
                    .targetRef(target)
                    .playerState(DiagnosticsTestSupport.samplePlayerState(98, 64, 200))
                    .topology(DiagnosticsTestSupport.sampleTopology(stamp, 50))
                    .captureDurationNanos(1_500_000L)
                    .build();
                sink.submitSnapshot(req);
            }

            // 11th attempt after > 5 s window must capture a fresh full topology
            clock.advanceMillis(6_000L);
            SnapshotStamp laterStamp = DiagnosticsTestSupport.sampleStamp(sessionId, clock.monotonicNanos(), 11);
            sink.submitSnapshot(FieldSnapshotRequest.builder(
                "snap-11", laterStamp, "GATE_REJECT:G05_TARGET_OBSTRUCTED")
                .targetRef(target)
                .topology(DiagnosticsTestSupport.sampleTopology(laterStamp, 50))
                .captureDurationNanos(1_200_000L)
                .build());

            Assertions.assertTrue(sink.flush(3_000L));
            Assertions.assertEquals(DiagnosticsHealthState.HEALTHY, sink.health().state());
            Assertions.assertEquals(0L, sink.health().gappedEventsCount());

            Path worldDir = Paths.get(sink.activeLogDirectoryPath().orElseThrow(AssertionError::new));
            Path snapshotsDir = worldDir.resolve("snapshots");

            JsonObject firstSnap = DiagnosticsTestSupport.readGzipJson(snapshotsDir.resolve("snap-1.json.gz"));
            Assertions.assertFalse(firstSnap.get("topologyThrottled").getAsBoolean());
            Assertions.assertTrue(firstSnap.has("topology"), "First snapshot must include full topology");

            for (int i = 2; i <= 10; i++) {
                JsonObject throttledSnap = DiagnosticsTestSupport.readGzipJson(
                    snapshotsDir.resolve("snap-" + i + ".json.gz"));
                Assertions.assertTrue(throttledSnap.get("topologyThrottled").getAsBoolean(),
                    "Snapshot " + i + " within 5s must throttle topology");
                Assertions.assertEquals("snap-1", throttledSnap.get("reusedTopologySnapshotId").getAsString());
                Assertions.assertFalse(throttledSnap.has("topology"),
                    "Throttled snapshot must not duplicate full topology cells");
            }

            JsonObject eleventhSnap = DiagnosticsTestSupport.readGzipJson(snapshotsDir.resolve("snap-11.json.gz"));
            Assertions.assertFalse(eleventhSnap.get("topologyThrottled").getAsBoolean());
            Assertions.assertTrue(eleventhSnap.has("topology"), "Snapshot after 5s window must refresh topology");

            // Zero synchronous disk IO on caller/main thread
            Assertions.assertFalse(
                fs.ioThreadNames().contains(callerThreadName),
                "Client/main thread MUST NEVER execute synchronous disk IO; threads=" + fs.ioThreadNames());
        }
    }

    @Test
    void exceedingFiveMsSoftBudgetDegradesSamplingAndDefersPeripheralSlices() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(
            1_766_535_100_000L, 20_000_000_000L);
        DiagnosticsConfig config = DiagnosticsConfig.builder(tempDir)
            .softCaptureBudgetNanos(5_000_000L) // 5 ms soft budget
            .build();

        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            config, new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {

            SessionId sessionId = new SessionId("sess-d02-budget");
            TaskId taskId = new TaskId("task-dense-base");
            TargetRef target = DiagnosticsTestSupport.sampleTarget(sessionId, 200, 70, 300);
            sink.openWorldSession(sessionId, new DimensionId(0), clock.epochMillis());
            sink.openTaskArchive(taskId, sessionId, "test-plugin", "密集设备现场抓取测试", clock.epochMillis());

            FieldSnapshotCaptureController controller = new FieldSnapshotCaptureController(sink, clock);
            SnapshotStamp stamp = DiagnosticsTestSupport.sampleStamp(sessionId, clock.monotonicNanos(), 100L);

            AtomicInteger peripheralCalls = new AtomicInteger(0);
            FieldSnapshotCaptureController.CaptureResult result = controller.captureField(
                "dense-snap-1",
                stamp,
                "GATE_REJECT:G05_DENSE_CHECK",
                taskId,
                target,
                () -> {
                    // Simulate dense-base core capture taking 6.5 ms (> 5 ms soft budget)
                    clock.advanceNanos(6_500_000L);
                    return new FieldSnapshotCaptureController.CoreFieldEvidence(
                        DiagnosticsTestSupport.samplePlayerState(198, 70, 300),
                        null,
                        Collections.emptyList(),
                        Collections.emptyList());
                },
                3,
                sliceIdx -> {
                    peripheralCalls.incrementAndGet();
                    clock.advanceNanos(3_000_000L); // 3 ms per peripheral slice
                    return DiagnosticsTestSupport.sampleTopology(stamp, 10 + sliceIdx);
                });

            Assertions.assertTrue(result.degradedSampling(), "Must trigger degraded sampling when > 5 ms");
            Assertions.assertEquals(3, result.deferredPeripheralSlices(), "All peripheral slices must defer off-frame");
            Assertions.assertEquals(0, peripheralCalls.get(), "Peripheral slices must not run in over-budget frame");
            Assertions.assertTrue(controller.hasPendingSupplements());

            // Advance subsequent client ticks to drain deferred peripheral topology slices
            int frames = 0;
            while (controller.hasPendingSupplements() && frames < 10) {
                clock.advanceMillis(50L);
                controller.tickPendingWork();
                frames++;
            }
            Assertions.assertFalse(controller.hasPendingSupplements());
            Assertions.assertEquals(3, peripheralCalls.get());
            Assertions.assertTrue(frames >= 2, "Deferred slices must be spread across multiple frames");

            Assertions.assertTrue(sink.flush(3_000L));
            Assertions.assertEquals(DiagnosticsHealthState.HEALTHY, sink.health().state(),
                "Exceeding 5 ms soft budget must degrade gracefully without failing diagnostics");

            Path taskDir = Paths.get(sink.taskArchiveDirectoryPath(taskId).orElseThrow(AssertionError::new));
            JsonObject primarySnap = DiagnosticsTestSupport.readGzipJson(
                taskDir.resolve("snapshots/dense-snap-1.json.gz"));
            Assertions.assertTrue(primarySnap.get("degradedSampling").getAsBoolean());
            Assertions.assertTrue(primarySnap.get("softBudgetExceeded").getAsBoolean());
            Assertions.assertEquals(6_500_000L, primarySnap.get("captureDurationNanos").getAsLong());

            for (int i = 0; i < 3; i++) {
                Path sliceFile = taskDir.resolve("snapshots/dense-snap-1-supplement-" + i + ".json.gz");
                Assertions.assertTrue(Files.exists(sliceFile), "Missing deferred supplement slice " + i);
                JsonObject sliceJson = DiagnosticsTestSupport.readGzipJson(sliceFile);
                Assertions.assertTrue(sliceJson.has("deferredSupplementStartNanos"));
                Assertions.assertTrue(sliceJson.has("deferredSupplementEndNanos"));
                Assertions.assertTrue(sliceJson.has("topology"));
            }

            // Verify DIAGNOSTICS_HEALTH recorded the soft-budget degradation duration
            List<JsonObject> timelineEvents = DiagnosticsTestSupport.readJsonLines(taskDir.resolve("timeline.jsonl"));
            boolean foundBudgetEvent = false;
            for (JsonObject ev : timelineEvents) {
                if ("SNAPSHOT_SOFT_BUDGET_DEGRADED".equals(ev.get("reasonCode").getAsString())) {
                    foundBudgetEvent = true;
                    Assertions.assertEquals("DIAGNOSTICS_HEALTH", ev.get("category").getAsString());
                }
            }
            Assertions.assertTrue(foundBudgetEvent, "Must emit DIAGNOSTICS_HEALTH record for 5ms soft budget");
        }
    }

    @Test
    void manualMultiFrameFullChunkExportCompletesAcrossTicks() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(
            1_766_535_200_000L, 30_000_000_000L);
        DiagnosticsConfig config = DiagnosticsConfig.builder(tempDir)
            .softCaptureBudgetNanos(5_000_000L)
            .build();

        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            config, new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {

            SessionId sessionId = new SessionId("sess-d02-export");
            sink.openWorldSession(sessionId, new DimensionId(0), clock.epochMillis());

            FieldSnapshotCaptureController controller = new FieldSnapshotCaptureController(sink, clock);
            SnapshotStamp stamp = DiagnosticsTestSupport.sampleStamp(sessionId, clock.monotonicNanos(), 200L);

            boolean started = controller.startFullChunkExport(
                "manual-export-1",
                stamp,
                null,
                5,
                idx -> {
                    clock.advanceNanos(3_000_000L); // 3 ms each -> at most 2 chunks per 5 ms frame
                    return DiagnosticsTestSupport.sampleTopology(stamp, 8);
                });
            Assertions.assertTrue(started);
            Assertions.assertTrue(controller.isChunkExportInProgress());

            int ticks = 0;
            while (controller.isChunkExportInProgress() && ticks < 10) {
                clock.advanceMillis(50L);
                controller.tickPendingWork();
                ticks++;
            }

            Assertions.assertFalse(controller.isChunkExportInProgress());
            Assertions.assertTrue(ticks >= 3, "5 chunks at 3ms each must span at least 3 frames under 5ms budget");

            Assertions.assertTrue(sink.flush(3_000L));
            Path snapshotsDir = Paths.get(sink.activeLogDirectoryPath().orElseThrow(AssertionError::new))
                .resolve("snapshots");
            for (int i = 0; i < 5; i++) {
                Path chunkFile = snapshotsDir.resolve("manual-export-1-chunk-" + i + ".json.gz");
                Assertions.assertTrue(Files.exists(chunkFile));
                JsonObject chunkJson = DiagnosticsTestSupport.readGzipJson(chunkFile);
                Assertions.assertEquals("MANUAL_FULL_CHUNK_EXPORT", chunkJson.get("triggerReason").getAsString());
                Assertions.assertTrue(chunkJson.has("topology"));
            }
        }
    }

    @Test
    void partialSliceRetriesOnLaterTicksAndLinksToSealedTaskWithinSameWorldOnly() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(1000L, 1L);
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(tempDir), new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {
            SessionId session = new SessionId("world");
            TaskId task = new TaskId("task");
            TargetRef target = DiagnosticsTestSupport.sampleTarget(session, 1, 2, 3);
            SnapshotStamp stamp = DiagnosticsTestSupport.sampleStamp(session, 1L, 100L);
            sink.openWorldSession(session, new DimensionId(0), clock.epochMillis());
            sink.openTaskArchive(task, session, "test", "field", clock.epochMillis());
            FieldSnapshotCaptureController controller = new FieldSnapshotCaptureController(sink, clock);
            AtomicInteger calls = new AtomicInteger();
            FieldSnapshotCaptureController.CaptureResult result = controller.captureField("origin", stamp, "GATE_REJECT",
                task, target, () -> new FieldSnapshotCaptureController.CoreFieldEvidence(null, null, null, null),
                1, index -> {
                    Assertions.assertEquals(0, index);
                    if (calls.incrementAndGet() < 3) {
                        return new SparseTopologySnapshot(stamp, target.position(), target.position(), null, null, true);
                    }
                    return DiagnosticsTestSupport.sampleTopology(stamp, 3);
                });
            Assertions.assertTrue(result.degradedSampling());
            Assertions.assertEquals(1, result.deferredPeripheralSlices());
            controller.tickPendingWork(100);
            Assertions.assertEquals(1, calls.get());
            controller.tickPendingWork(101);
            controller.tickPendingWork(101);
            Assertions.assertEquals(2, calls.get());
            Assertions.assertFalse(sink.reusableTopologySnapshotId(target, "GATE_REJECT", 1L).isPresent());
            sink.closeTaskArchive(task, TaskState.CANCELLED, "stop", "", clock.epochMillis());
            controller.tickPendingWork(102);
            Assertions.assertFalse(controller.hasPendingSupplements());
            Assertions.assertEquals(3, calls.get());
            Assertions.assertTrue(sink.flush(3000));
            Path world = Paths.get(sink.activeLogDirectoryPath().get());
            Path archive = Paths.get(sink.taskArchiveDirectoryPath(task).get());
            Path part = Paths.get("snapshots/origin-supplement-0.json.gz");
            Assertions.assertFalse(Files.exists(archive.resolve(part)));
            JsonObject json = DiagnosticsTestSupport.readGzipJson(world.resolve(part));
            Assertions.assertEquals("origin", json.getAsJsonObject("metadata").get("primarySnapshotId").getAsString());
            Assertions.assertEquals("task", json.get("taskId").getAsString());
            Assertions.assertEquals("origin-supplement-0", sink.reusableTopologySnapshotId(target, "GATE_REJECT", 2L).get());
            TargetRef replaced = new TargetRef(session, target.dimensionId(), target.position(), "side:north",
                2L, target.resourceKey());
            Assertions.assertFalse(sink.reusableTopologySnapshotId(replaced, "GATE_REJECT", 2L).isPresent());
            sink.openWorldSession(new SessionId("next"), new DimensionId(0), clock.epochMillis());
            sink.submitSnapshot(FieldSnapshotRequest.builder("late", stamp, "DEFERRED_SUPPLEMENT").taskId(task).build());
            Assertions.assertTrue(sink.flush(3000));
            Assertions.assertFalse(Files.exists(Paths.get(sink.activeLogDirectoryPath().get()).resolve("snapshots/late.json.gz")));
        }
    }

    @Test
    void deferredCoreBudgetMissingTimeoutAndCancellationNeverSpinOrReenterCapture() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(1000L, 1L);
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(tempDir), new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {
            SessionId session = new SessionId("world");
            sink.openWorldSession(session, new DimensionId(0), clock.epochMillis());
            FieldSnapshotCaptureController controller = new FieldSnapshotCaptureController(sink, clock);
            AtomicInteger calls = new AtomicInteger();
            for (int i = 0; i < 3; i++) {
                SnapshotStamp stamp = DiagnosticsTestSupport.sampleStamp(session, clock.monotonicNanos(), i);
                controller.captureField("sample-" + i, stamp, "TASK_FAILED", null, null, () -> {
                    clock.advanceMillis(6);
                    return new FieldSnapshotCaptureController.CoreFieldEvidence(null, null, null, null);
                }, 1, index -> {
                    calls.incrementAndGet();
                    return null;
                });
                controller.tickPendingWork(i);
                if (i == 1) clock.advanceMillis(6000);
                if (i == 2) controller.cancelSessionWork(session);
                controller.tickPendingWork(i + 1);
                Assertions.assertFalse(controller.hasPendingSupplements());
            }
            Assertions.assertEquals(1, calls.get());
            Assertions.assertTrue(sink.flush(3000));
            String timeline = DiagnosticsTestSupport.readUtf8(Paths.get(sink.activeLogDirectoryPath().get()).resolve("timeline.jsonl"));
            Assertions.assertTrue(timeline.contains("SNAPSHOT_SUPPLEMENT_MISSING"));
            Assertions.assertTrue(timeline.contains("SNAPSHOT_SUPPLEMENT_TIMEOUT"));
            Assertions.assertTrue(timeline.contains("SNAPSHOT_SUPPLEMENT_CANCELLED"));
            Assertions.assertFalse(FieldSnapshotCaptureController.triggersCapture(DiagnosticsEvent.builder(
                "self", "platform-diagnostics", DiagCategory.UNCAUGHT_ERROR, DiagSeverity.ERROR).build()));
            Assertions.assertTrue(FieldSnapshotCaptureController.triggersCapture(DiagnosticsEvent.builder(
                "no-task", "platform-runtime", DiagCategory.GATE_REJECT, DiagSeverity.WARN).build()));
        }
    }

    @Test
    void tenSameTickRejectsKeepAllCoresButShareOnePendingTopology() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(1000L, 1L);
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(tempDir), new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {
            SessionId session = new SessionId("world");
            sink.openWorldSession(session, new DimensionId(0), clock.epochMillis());
            FieldSnapshotCaptureController controller = new FieldSnapshotCaptureController(sink, clock);
            TargetRef ref = DiagnosticsTestSupport.sampleTarget(session, 1, 2, 3);
            SnapshotStamp stamp = DiagnosticsTestSupport.sampleStamp(session, 1L, 1L);
            AtomicInteger scans = new AtomicInteger();
            AtomicInteger cores = new AtomicInteger();
            for (int i = 0; i < 10; i++) {
                controller.captureField("reject-" + i, stamp, "GATE_REJECT:G06", null, ref, () ->
                    new FieldSnapshotCaptureController.CoreFieldEvidence(
                        DiagnosticsTestSupport.samplePlayerState(cores.incrementAndGet(), 4, 3), null, null, null),
                    1, index -> scans.incrementAndGet() == 1
                        ? new SparseTopologySnapshot(stamp, ref.position(), ref.position(), null, null, true)
                        : DiagnosticsTestSupport.sampleTopology(stamp, 10));
            }
            Assertions.assertEquals(10, cores.get());
            Assertions.assertEquals(1, scans.get());
            Assertions.assertFalse(sink.reusableTopologySnapshotId(ref, "GATE_REJECT", 2L).isPresent());
            controller.tickPendingWork(2);
            Assertions.assertFalse(controller.hasPendingSupplements());
            Assertions.assertEquals(2, scans.get());
            Assertions.assertTrue(sink.flush(3000));
            Path dir = Paths.get(sink.activeLogDirectoryPath().get()).resolve("snapshots");
            Assertions.assertTrue(Files.exists(dir.resolve("reject-0-supplement-0.json.gz")));
            for (int i = 1; i < 10; i++) {
                JsonObject snap = DiagnosticsTestSupport.readGzipJson(dir.resolve("reject-" + i + ".json.gz"));
                Assertions.assertTrue(snap.has("playerState"));
                Assertions.assertFalse(snap.has("reusedTopologySnapshotId"));
                Assertions.assertEquals("PENDING", snap.getAsJsonObject("metadata").get("topologyState").getAsString());
                Assertions.assertEquals("reject-0-supplement-0",
                    snap.getAsJsonObject("metadata").get("pendingTopologySnapshotId").getAsString());
                Assertions.assertFalse(Files.exists(dir.resolve("reject-" + i + "-supplement-0.json.gz")));
            }
        }
    }

    private static final class ThreadRecordingFileSystem implements DiagnosticsFileSystem {

        private final DiagnosticsFileSystem delegate;
        private final Set<String> ioThreads = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

        private ThreadRecordingFileSystem(DiagnosticsFileSystem delegate) {
            this.delegate = delegate;
        }

        Set<String> ioThreadNames() {
            return ioThreads;
        }

        private void recordThread() {
            ioThreads.add(Thread.currentThread().getName());
        }

        @Override
        public void createDirectories(Path directory) throws IOException {
            recordThread();
            delegate.createDirectories(directory);
        }

        @Override
        public OutputStream openAppend(Path file) throws IOException {
            recordThread();
            return delegate.openAppend(file);
        }

        @Override
        public void writeBytes(Path file, byte[] content) throws IOException {
            recordThread();
            delegate.writeBytes(file, content);
        }

        @Override
        public byte[] readBytes(Path file) throws IOException {
            recordThread();
            return delegate.readBytes(file);
        }

        @Override
        public boolean exists(Path path) {
            recordThread();
            return delegate.exists(path);
        }

        @Override
        public boolean isDirectory(Path path) {
            recordThread();
            return delegate.isDirectory(path);
        }

        @Override
        public List<Path> listDirectories(Path parent) throws IOException {
            recordThread();
            return delegate.listDirectories(parent);
        }

        @Override
        public long directorySizeBytes(Path directory) throws IOException {
            recordThread();
            return delegate.directorySizeBytes(directory);
        }

        @Override
        public void deleteRecursively(Path directory) throws IOException {
            recordThread();
            delegate.deleteRecursively(directory);
        }
    }
}
