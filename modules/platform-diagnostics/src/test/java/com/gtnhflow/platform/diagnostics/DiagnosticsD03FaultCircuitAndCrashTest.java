package com.gtnhflow.platform.diagnostics;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Acceptance tests for D03:
 * <ul>
 *   <li>Disk write failure trips independent health alert, blocks new action reservations, never
 *       blocks emergency stop, records gap intervals, and reconciles gaps on recovery without
 *       auto-resuming old tasks.</li>
 *   <li>Bounded queue high watermark alerts independently, rejects new action budget reservations,
 *       never blocks emergency stop, and recovers once drained.</li>
 *   <li>Abnormal forced exit / crash leaves unclosed archives that are automatically marked
 *       {@code INCOMPLETE} on restart, protected from cleanup, and never silently appended to.</li>
 *   <li>Rolling retention prunes oldest completed task archives beyond cap while protecting active,
 *       exporting, and unresolved-fault/incomplete directories.</li>
 * </ul>
 */
final class DiagnosticsD03FaultCircuitAndCrashTest {

    @TempDir
    Path tempDir;

    @Test
    void writeFailureTripsCircuitRejectsNewActionsNeverBlocksEmergencyStopAndReconcilesGaps() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(
            1_766_536_000_000L, 40_000_000_000L);
        FaultInjectingFileSystem fs = new FaultInjectingFileSystem(new NioDiagnosticsFileSystem());
        List<DiagnosticsHealthSnapshot> alerts = new CopyOnWriteArrayList<DiagnosticsHealthSnapshot>();

        DiagnosticsConfig config = DiagnosticsConfig.builder(tempDir)
            .writeRecoveryCooldownMs(5_000L)
            .build();

        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            config, fs, clock, alerts::add)) {

            SessionId sessionId = new SessionId("sess-d03-disk");
            sink.openWorldSession(sessionId, new DimensionId(0), clock.epochMillis());
            Assertions.assertTrue(sink.flush(3_000L));
            Assertions.assertEquals(DiagnosticsHealthState.HEALTHY, sink.health().state());

            // Inject disk write failure; callers intentionally pass colliding sequence numbers (1L)
            // to prove BlackBoxDiagnosticsSink allocates strictly monotonic authoritative sequences
            // without colliding with WORLD_SESSION_OPENED (seq=1) or corrupting FaultGapBuffer intervals.
            fs.setFailWrites(true);

            sink.record(DiagnosticsEvent.builder(
                "evt-fail-1",
                "platform-runtime",
                DiagCategory.ACTION_TRACE,
                DiagSeverity.INFO)
                .sequenceNumber(1L)
                .epochMillis(clock.epochMillis())
                .sessionId(sessionId)
                .reasonCode("ACTION_DISPATCHED")
                .message("触发磁盘满写入失败")
                .build());
            Assertions.assertTrue(sink.flush(3_000L));

            DiagnosticsHealthSnapshot failedHealth = sink.health();
            Assertions.assertEquals(DiagnosticsHealthState.WRITE_FAILED, failedHealth.state());
            Assertions.assertFalse(failedHealth.canAcceptNewActions());
            Assertions.assertEquals(1L, failedHealth.gappedEventsCount());
            Assertions.assertFalse(alerts.isEmpty(), "Independent health alert listener must fire");

            // New action budget reservation MUST be rejected while WRITE_FAILED
            Assertions.assertFalse(sink.reserveBudget(new ActionId("act-blocked"), 4));

            // Additional normal events (all passing colliding caller seq=1) get unique authoritative seqs 3..6
            for (int i = 1; i <= 4; i++) {
                sink.record(DiagnosticsEvent.builder(
                    "evt-gapped-" + i,
                    "platform-runtime",
                    DiagCategory.PERCEPTION_EVENT,
                    DiagSeverity.INFO)
                    .sequenceNumber(1L)
                    .epochMillis(clock.epochMillis())
                    .sessionId(sessionId)
                    .reasonCode("PASSIVE_SAMPLE")
                    .message("故障期间事件 #" + i)
                    .build());
            }

            // Emergency stop MUST NEVER block even while disk write is failed! (authoritative seq=7)
            long estopStart = System.nanoTime();
            sink.record(DiagnosticsEvent.builder(
                "evt-emergency-stop",
                "platform-runtime",
                DiagCategory.TASK_LIFECYCLE,
                DiagSeverity.CRITICAL)
                .sequenceNumber(1L)
                .epochMillis(clock.epochMillis())
                .sessionId(sessionId)
                .reasonCode("EMERGENCY_STOP_TRIGGERED")
                .message("急停已立即释放全部控制权")
                .build());
            long estopElapsedMs = (System.nanoTime() - estopStart) / 1_000_000L;
            Assertions.assertTrue(estopElapsedMs < 200L, "Emergency stop must return immediately, took " + estopElapsedMs + " ms");

            // Restore disk writability and probe recovery
            fs.setFailWrites(false);
            sink.requestRecoveryProbe();
            Assertions.assertTrue(sink.flush(3_000L));

            Assertions.assertEquals(DiagnosticsHealthState.HEALTHY, sink.health().state());
            Assertions.assertTrue(sink.health().canAcceptNewActions());

            Path worldTimeline = Paths.get(sink.activeLogDirectoryPath().orElseThrow(AssertionError::new))
                .resolve("timeline.jsonl");
            List<JsonObject> lines = DiagnosticsTestSupport.readJsonLines(worldTimeline);
            boolean foundGapReconcile = false;
            long prevSeq = 0L;
            for (JsonObject line : lines) {
                long seq = line.get("sequenceNumber").getAsLong();
                Assertions.assertTrue(seq > prevSeq, "Authoritative sequenceNumber must strictly increase: " + seq + " <= " + prevSeq);
                prevSeq = seq;
                if ("DIAGNOSTICS_GAP_RECONCILED".equals(line.get("reasonCode").getAsString())) {
                    foundGapReconcile = true;
                    JsonObject details = line.getAsJsonObject("details");
                    Assertions.assertEquals("false", details.get("autoResumeOldTasks").getAsString());
                    Assertions.assertTrue(details.get("gapIntervals").getAsString().contains("2.."),
                        "Gap interval must track authoritative sink sequences starting at 2, got " + details.get("gapIntervals"));
                }
            }
            Assertions.assertTrue(foundGapReconcile, "Recovery must explicitly write missed gap intervals");
        }
    }

    @Test
    void highWatermarkBlocksNewActionsWithoutBlockingEmergencyStop() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(
            1_766_536_100_000L, 50_000_000_000L);
        CountDownLatch writerEntered = new CountDownLatch(1);
        CountDownLatch releaseWriter = new CountDownLatch(1);
        BlockingFileSystem fs = new BlockingFileSystem(new NioDiagnosticsFileSystem(), writerEntered, releaseWriter);
        List<DiagnosticsHealthSnapshot> alerts = new CopyOnWriteArrayList<DiagnosticsHealthSnapshot>();

        DiagnosticsConfig config = DiagnosticsConfig.builder(tempDir)
            .queueCapacityEvents(10)
            .highWatermarkEvents(4)
            .lowWatermarkEvents(2)
            .build();

        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            config, fs, clock, alerts::add)) {

            SessionId sessionId = new SessionId("sess-d03-hwm");
            sink.openWorldSession(sessionId, new DimensionId(0), clock.epochMillis());
            Assertions.assertTrue(sink.flush(3_000L));

            // Block writer on next disk write
            fs.armBlockOnNextWrite();

            // First event enters worker and blocks on disk IO; subsequent events fill bounded queue
            for (int i = 1; i <= 6; i++) {
                sink.record(DiagnosticsEvent.builder(
                    "evt-hwm-" + i,
                    "platform-perception",
                    DiagCategory.PERCEPTION_EVENT,
                    DiagSeverity.INFO)
                    .sequenceNumber(100L + i)
                    .epochMillis(clock.epochMillis())
                    .sessionId(sessionId)
                    .reasonCode("BULK_SAMPLE")
                    .message("队列堆积事件 #" + i)
                    .build());
                if (i == 1) {
                    Assertions.assertTrue(writerEntered.await(3L, TimeUnit.SECONDS));
                }
            }

            Assertions.assertEquals(DiagnosticsHealthState.DEGRADED_HIGH_WATERMARK, sink.health().state());
            Assertions.assertFalse(sink.health().canAcceptNewActions());
            Assertions.assertFalse(sink.reserveBudget(new ActionId("act-rejected-hwm"), 2));
            Assertions.assertFalse(alerts.isEmpty(), "High watermark must emit independent alert");

            // Emergency stop uses reserved tail and NEVER blocks
            long estopStart = System.nanoTime();
            sink.record(DiagnosticsEvent.builder(
                "evt-hwm-estop",
                "platform-runtime",
                DiagCategory.TASK_LIFECYCLE,
                DiagSeverity.CRITICAL)
                .sequenceNumber(200L)
                .epochMillis(clock.epochMillis())
                .sessionId(sessionId)
                .reasonCode("EMERGENCY_STOP_TRIGGERED")
                .message("高水位下急停仍立即放行")
                .build());
            long elapsedMs = (System.nanoTime() - estopStart) / 1_000_000L;
            Assertions.assertTrue(elapsedMs < 200L, "Emergency stop must never block on high watermark");

            // Unblock disk IO -> queue drains and recovers to HEALTHY
            releaseWriter.countDown();
            Assertions.assertTrue(sink.flush(3_000L));
            Assertions.assertEquals(DiagnosticsHealthState.HEALTHY, sink.health().state());
            Assertions.assertTrue(sink.health().canAcceptNewActions());

            Path worldTimeline = Paths.get(sink.activeLogDirectoryPath().orElseThrow(AssertionError::new))
                .resolve("timeline.jsonl");
            String timelineText = DiagnosticsTestSupport.readUtf8(worldTimeline);
            Assertions.assertTrue(timelineText.contains("evt-hwm-estop"),
                "Emergency stop event admitted in reserved tail must be persisted");
        }
    }

    @Test
    void abnormalExitDetectedAsIncompleteOnRestartProtectedAndNeverSilentlyAppended() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(
            1_766_536_200_000L, 60_000_000_000L);
        DiagnosticsConfig config = DiagnosticsConfig.builder(tempDir)
            .maxCompletedTaskArchives(2)
            .build();

        // Simulate a crashed process that left OPEN world-session and task archives on disk
        Path crashedWorldDir = tempDir.resolve("world-sessions/20261224_120000000_sess-crash");
        Path crashedTaskDir = tempDir.resolve("sessions/20261224_120000000_task-crash");
        Files.createDirectories(crashedWorldDir.resolve("snapshots"));
        Files.createDirectories(crashedTaskDir.resolve("snapshots"));

        DiagnosticsJsonCodec codec = new DiagnosticsJsonCodec();
        String openWorldStatus = codec.encodeArchiveStatus(
            "OPEN", "WORLD_SESSION", "sess-crash", "", 1_766_536_000_000L, null, 3L, 0L, "", false, false, "ACTIVE");
        String openTaskStatus = codec.encodeArchiveStatus(
            "OPEN", "TASK_ARCHIVE", "task-crash", "sess-crash", 1_766_536_000_000L, null, 2L, 0L, "", false, false, "ACTIVE");
        Files.write(crashedWorldDir.resolve(ArchiveRetentionManager.STATUS_FILE_NAME),
            openWorldStatus.getBytes(StandardCharsets.UTF_8));
        Files.write(crashedTaskDir.resolve(ArchiveRetentionManager.STATUS_FILE_NAME),
            openTaskStatus.getBytes(StandardCharsets.UTF_8));
        Files.write(crashedTaskDir.resolve("timeline.jsonl"),
            "{\"eventId\":\"before-crash\"}\n".getBytes(StandardCharsets.UTF_8));
        long crashedTimelineSizeBefore = Files.size(crashedTaskDir.resolve("timeline.jsonl"));

        // Restart diagnostics sink pointing at the same root directory
        try (BlackBoxDiagnosticsSink restarted = new BlackBoxDiagnosticsSink(
            config, new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {

            Assertions.assertTrue(restarted.flush(3_000L));

            // Both crashed archives MUST be marked INCOMPLETE
            JsonObject worldStatusAfter = new JsonParser()
                .parse(DiagnosticsTestSupport.readUtf8(crashedWorldDir.resolve(ArchiveRetentionManager.STATUS_FILE_NAME)))
                .getAsJsonObject();
            Assertions.assertEquals("INCOMPLETE", worldStatusAfter.get("status").getAsString());
            Assertions.assertTrue(worldStatusAfter.get("incomplete").getAsBoolean());
            Assertions.assertEquals("UNEXPECTED_SHUTDOWN_DETECTED", worldStatusAfter.get("reason").getAsString());

            JsonObject taskStatusAfter = new JsonParser()
                .parse(DiagnosticsTestSupport.readUtf8(crashedTaskDir.resolve(ArchiveRetentionManager.STATUS_FILE_NAME)))
                .getAsJsonObject();
            Assertions.assertEquals("INCOMPLETE", taskStatusAfter.get("status").getAsString());
            Assertions.assertTrue(taskStatusAfter.get("incomplete").getAsBoolean());

            Path crashedSummary = crashedTaskDir.resolve("summary.md");
            Assertions.assertTrue(Files.exists(crashedSummary), "Crashed task must receive incomplete crash notice");
            Assertions.assertTrue(DiagnosticsTestSupport.readUtf8(crashedSummary).contains("不完整"));

            // Open a new session & 4 completed tasks (> maxCompletedTaskArchives=2) to verify:
            // 1) Oldest completed tasks ARE pruned,
            // 2) Crashed INCOMPLETE archive is protected and NEVER appended to,
            // 3) Active task archive is protected.
            SessionId freshSession = new SessionId("sess-fresh");
            restarted.openWorldSession(freshSession, new DimensionId(0), clock.epochMillis());

            TaskId activeTask = new TaskId("task-active");
            restarted.openTaskArchive(activeTask, freshSession, "test-plugin", "活动中任务", clock.epochMillis());

            for (int i = 1; i <= 4; i++) {
                clock.advanceMillis(100L);
                TaskId completed = new TaskId("task-done-" + i);
                restarted.openTaskArchive(completed, freshSession, "test-plugin", "完成任务 " + i, clock.epochMillis());
                clock.advanceMillis(50L);
                restarted.closeTaskArchive(completed, TaskState.SUCCEEDED, "", "完成", clock.epochMillis());
            }

            Assertions.assertTrue(restarted.flush(3_000L));

            // Crashed task archive must still exist and its timeline must remain untouched
            Assertions.assertTrue(Files.exists(crashedTaskDir), "Incomplete crash archive must be protected from retention");
            Assertions.assertEquals(crashedTimelineSizeBefore, Files.size(crashedTaskDir.resolve("timeline.jsonl")));

            // Active task archive must still exist
            Path activeTaskDir = Paths.get(restarted.taskArchiveDirectoryPath(activeTask).orElseThrow(AssertionError::new));
            Assertions.assertTrue(Files.exists(activeTaskDir), "Active task archive must be protected from retention");

            // Oldest completed task-done-1 and task-done-2 must have been pruned, keeping task-done-3 and task-done-4
            Assertions.assertFalse(Files.exists(Paths.get(restarted.taskArchiveDirectoryPath(new TaskId("task-done-1")).get())));
            Assertions.assertFalse(Files.exists(Paths.get(restarted.taskArchiveDirectoryPath(new TaskId("task-done-2")).get())));
            Assertions.assertTrue(Files.exists(Paths.get(restarted.taskArchiveDirectoryPath(new TaskId("task-done-3")).get())));
            Assertions.assertTrue(Files.exists(Paths.get(restarted.taskArchiveDirectoryPath(new TaskId("task-done-4")).get())));
        }
    }

    @Test
    void rollingRetentionProtectsExportingAndUnresolvedFaultArchivesAndReservationsReleaseCleanly() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(
            1_766_536_300_000L, 70_000_000_000L);
        DiagnosticsConfig config = DiagnosticsConfig.builder(tempDir)
            .maxCompletedTaskArchives(1)
            .queueCapacityEvents(16)
            .highWatermarkEvents(8)
            .lowWatermarkEvents(4)
            .build();

        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            config, new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {

            // Verify budget reservation & release accounting
            ActionId a1 = new ActionId("act-res-1");
            ActionId a2 = new ActionId("act-res-2");
            Assertions.assertTrue(sink.reserveBudget(a1, 6));
            Assertions.assertFalse(sink.reserveBudget(a1, 1), "Duplicate reservation for same ActionId must fail");
            Assertions.assertFalse(sink.reserveBudget(a2, 4), "Projected 6+4 > highWatermark(8) must reject");
            sink.releaseUnusedReservation(a1);
            Assertions.assertTrue(sink.reserveBudget(a2, 4), "Released reservation must restore available budget");
            sink.releaseUnusedReservation(a2);

            SessionId sessionId = new SessionId("sess-protect");
            sink.openWorldSession(sessionId, new DimensionId(0), clock.epochMillis());

            TaskId exportingTask = new TaskId("task-exporting");
            sink.openTaskArchive(exportingTask, sessionId, "test-plugin", "导出保护任务", clock.epochMillis());
            Path exportingDir = Paths.get(sink.taskArchiveDirectoryPath(exportingTask).orElseThrow(AssertionError::new));
            sink.beginArchiveExport(exportingDir);
            clock.advanceMillis(50L);
            sink.closeTaskArchive(exportingTask, TaskState.SUCCEEDED, "", "完成", clock.epochMillis());

            clock.advanceMillis(100L);
            TaskId faultTask = new TaskId("task-unresolved-fault");
            sink.markTaskUnresolvedFault(faultTask, true);
            sink.openTaskArchive(faultTask, sessionId, "test-plugin", "未结故障任务", clock.epochMillis());
            clock.advanceMillis(50L);
            sink.closeTaskArchive(faultTask, TaskState.FAILED, "MUTATION_UNRESOLVED", "待核对", clock.epochMillis());

            clock.advanceMillis(100L);
            TaskId normalOld = new TaskId("task-normal-old");
            sink.openTaskArchive(normalOld, sessionId, "test-plugin", "普通旧任务", clock.epochMillis());
            clock.advanceMillis(50L);
            sink.closeTaskArchive(normalOld, TaskState.SUCCEEDED, "", "完成", clock.epochMillis());

            clock.advanceMillis(100L);
            TaskId normalNew = new TaskId("task-normal-new");
            sink.openTaskArchive(normalNew, sessionId, "test-plugin", "普通新任务", clock.epochMillis());
            clock.advanceMillis(50L);
            sink.closeTaskArchive(normalNew, TaskState.SUCCEEDED, "", "完成", clock.epochMillis());

            Assertions.assertTrue(sink.flush(3_000L));

            Assertions.assertTrue(Files.exists(exportingDir), "Exporting archive must be protected");
            Assertions.assertTrue(
                Files.exists(Paths.get(sink.taskArchiveDirectoryPath(faultTask).get())),
                "Unresolved-fault archive must be protected");
            Assertions.assertFalse(
                Files.exists(Paths.get(sink.taskArchiveDirectoryPath(normalOld).get())),
                "Oldest unprotected completed task must be pruned when cap=1");
            Assertions.assertTrue(
                Files.exists(Paths.get(sink.taskArchiveDirectoryPath(normalNew).get())),
                "Newest completed task must be retained");

            sink.endArchiveExport(exportingDir);
        }
    }

    @Test
    void sinkAllocatesStrictlyMonotonicSessionSequencesEvenWhenCallerSequencesCollide() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(
            1_766_536_400_000L, 80_000_000_000L);
        DiagnosticsConfig config = DiagnosticsConfig.defaults(tempDir);

        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            config, new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {

            SessionId sessionId = new SessionId("sess-mono-seq");
            sink.openWorldSession(sessionId, new DimensionId(0), clock.epochMillis());

            // Caller repeatedly passes sequenceNumber=1 and 2 (colliding with internal WORLD_SESSION_OPENED=1)
            for (int i = 0; i < 4; i++) {
                long collidingCallerSeq = (i % 2) + 1L;
                sink.record(DiagnosticsEvent.builder(
                    "evt-collide-" + i,
                    "platform-runtime",
                    DiagCategory.PERCEPTION_EVENT,
                    DiagSeverity.INFO)
                    .sequenceNumber(collidingCallerSeq)
                    .epochMillis(clock.epochMillis())
                    .sessionId(sessionId)
                    .reasonCode("SAMPLE")
                    .message("序号单调性校验 #" + i)
                    .build());
            }

            Assertions.assertTrue(sink.flush(3_000L));
            Path timeline = Paths.get(sink.activeLogDirectoryPath().orElseThrow(AssertionError::new))
                .resolve("timeline.jsonl");
            List<JsonObject> lines = DiagnosticsTestSupport.readJsonLines(timeline);
            Assertions.assertEquals(5, lines.size(), "Expected WORLD_SESSION_OPENED + 4 events");

            for (int i = 0; i < lines.size(); i++) {
                long expectedSeq = i + 1L;
                JsonObject obj = lines.get(i);
                Assertions.assertEquals(expectedSeq, obj.get("sequenceNumber").getAsLong());
                if (i > 0) {
                    long expectedCallerSeq = ((i - 1) % 2) + 1L;
                    Assertions.assertEquals(expectedCallerSeq, obj.get("callerSequenceNumber").getAsLong());
                }
            }
        }
    }

    @Test
    void queueLossBelongsToTheOriginalTaskAndWorldEvenWhenNextSessionIsAlreadyQueued() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(1_766_536_500_000L, 1L);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        BlockingFileSystem fs = new BlockingFileSystem(new NioDiagnosticsFileSystem(), entered, release);
        DiagnosticsConfig config = DiagnosticsConfig.builder(tempDir)
            .queueCapacityEvents(12).highWatermarkEvents(4).lowWatermarkEvents(2).build();
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(config, fs, clock, null)) {
            SessionId first = new SessionId("first");
            SessionId second = new SessionId("second");
            TaskId task = new TaskId("affected");
            TaskId other = new TaskId("unaffected");
            sink.openWorldSession(first, new DimensionId(0), clock.epochMillis());
            sink.openTaskArchive(task, first, "test", "affected", clock.epochMillis());
            sink.openTaskArchive(other, first, "test", "other", clock.epochMillis());
            Assertions.assertTrue(sink.flush(3_000L));
            Path worldDir = Paths.get(sink.activeLogDirectoryPath().get());
            Path taskDir = Paths.get(sink.taskArchiveDirectoryPath(task).get());
            Path otherDir = Paths.get(sink.taskArchiveDirectoryPath(other).get());
            fs.armBlockOnNextWrite();
            try {
                sink.record(sampleEvent(first, null, "blocking"));
                Assertions.assertTrue(entered.await(3L, TimeUnit.SECONDS));
                for (int i = 0; i < 3; i++) {
                    sink.record(sampleEvent(first, null, "queued-" + i));
                }
                sink.record(sampleEvent(first, task, "lost-event")); // #8
                sink.submitSnapshot(FieldSnapshotRequest.builder("lost-snapshot",
                    DiagnosticsTestSupport.sampleStamp(first, 10L, 1L), "REJECT").taskId(task).build()); // #9
                sink.closeTaskArchive(task, TaskState.FAILED, "FAULT", "", clock.epochMillis());
                sink.closeTaskArchive(other, TaskState.SUCCEEDED, "", "", clock.epochMillis());
                sink.closeWorldSession(first, "LEFT", clock.epochMillis());
                sink.openWorldSession(second, new DimensionId(1), clock.epochMillis());
                Assertions.assertEquals(2L, sink.health().gappedEventsCount());
            } finally {
                release.countDown();
            }
            Assertions.assertTrue(sink.flush(3_000L));
            Path newDir = Paths.get(sink.activeLogDirectoryPath().get());
            sink.closeWorldSession(second, "LEFT", clock.epochMillis());
            Assertions.assertTrue(sink.flush(3_000L));
            for (Path affected : new Path[] { worldDir, taskDir }) {
                JsonObject status = readStatus(affected);
                Assertions.assertEquals("COMPLETE_WITH_GAPS", status.get("status").getAsString());
                Assertions.assertTrue(status.get("incomplete").getAsBoolean());
                Assertions.assertEquals(2L, status.get("gappedEventsCount").getAsLong());
                String intervals = "";
                long previous = 0L;
                for (JsonObject record : DiagnosticsTestSupport.readJsonLines(affected.resolve("timeline.jsonl"))) {
                    long sequence = record.get("sequenceNumber").getAsLong();
                    Assertions.assertTrue(previous < sequence);
                    previous = sequence;
                    if ("DIAGNOSTICS_GAP_RECONCILED".equals(record.get("reasonCode").getAsString())) {
                        intervals = record.getAsJsonObject("details").get("gapIntervals").getAsString();
                        Assertions.assertEquals(first.value(), record.get("sessionId").getAsString());
                    }
                }
                Assertions.assertEquals("[8..9]", intervals);
            }
            Assertions.assertTrue(DiagnosticsTestSupport.readUtf8(taskDir.resolve("summary.md")).contains("不完整"));
            Assertions.assertEquals("COMPLETE", readStatus(otherDir).get("status").getAsString());
            Assertions.assertEquals("COMPLETE", readStatus(newDir).get("status").getAsString());
            List<JsonObject> fresh = DiagnosticsTestSupport.readJsonLines(newDir.resolve("timeline.jsonl"));
            Assertions.assertEquals(2, fresh.size());
            Assertions.assertEquals(1L, fresh.get(0).get("sequenceNumber").getAsLong());
            Assertions.assertEquals(2L, fresh.get(1).get("sequenceNumber").getAsLong());
        }
    }

    @Test
    void interleavedTaskOverflowKeepsExactCountsAndLabelsEstimatedRanges() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(1_766_536_500_000L, 1L);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        BlockingFileSystem fs = new BlockingFileSystem(new NioDiagnosticsFileSystem(), entered, release);
        DiagnosticsConfig config = DiagnosticsConfig.builder(tempDir)
            .queueCapacityEvents(8).highWatermarkEvents(4).lowWatermarkEvents(2).faultBufferCapacity(8).build();
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(config, fs, clock, null)) {
            SessionId session = new SessionId("interleaved");
            TaskId a = new TaskId("A");
            TaskId b = new TaskId("B");
            sink.openWorldSession(session, new DimensionId(0), clock.epochMillis());
            sink.openTaskArchive(a, session, "test", "A", clock.epochMillis());
            sink.openTaskArchive(b, session, "test", "B", clock.epochMillis());
            Assertions.assertTrue(sink.flush(3_000L));
            fs.armBlockOnNextWrite();
            try {
                sink.record(sampleEvent(session, null, "blocking"));
                Assertions.assertTrue(entered.await(3L, TimeUnit.SECONDS));
                for (int i = 0; i < 3; i++) {
                    sink.record(sampleEvent(session, null, "accepted-" + i));
                }
                for (int i = 0; i < 10; i++) {
                    sink.record(sampleEvent(session, a, "drop-a-" + i));
                    sink.record(sampleEvent(session, b, "drop-b-" + i));
                }
                Assertions.assertEquals(3, sink.health().queuedEvents());
                Assertions.assertEquals(20L, sink.health().gappedEventsCount());
            } finally {
                release.countDown();
            }
            Path world = Paths.get(sink.activeLogDirectoryPath().get());
            sink.closeTaskArchive(a, TaskState.FAILED, "FAULT", "", clock.epochMillis());
            sink.closeTaskArchive(b, TaskState.FAILED, "FAULT", "", clock.epochMillis());
            sink.closeWorldSession(session, "LEFT", clock.epochMillis());
            Assertions.assertTrue(sink.flush(3_000L));
            JsonObject worldGaps = gapNotice(world).getAsJsonObject("details");
            Assertions.assertEquals("[8..27]", worldGaps.get("gapIntervals").getAsString());
            Assertions.assertFalse(worldGaps.get("gapIntervalsEstimated").getAsBoolean());
            Assertions.assertEquals(20L, readStatus(world).get("gappedEventsCount").getAsLong());
            for (TaskId task : new TaskId[] { a, b }) {
                Path dir = Paths.get(sink.taskArchiveDirectoryPath(task).get());
                Assertions.assertEquals(10L, readStatus(dir).get("gappedEventsCount").getAsLong());
                JsonObject notice = gapNotice(dir);
                Assertions.assertEquals(task.value(), notice.get("taskId").getAsString());
                JsonObject gaps = notice.getAsJsonObject("details");
                Assertions.assertTrue(gaps.get("gapIntervalsEstimated").getAsBoolean());
                Assertions.assertEquals(2L, gaps.get("overflowedIntervalMerges").getAsLong());
                Assertions.assertEquals(a.equals(task)
                        ? "[8, 10, 12, 14, 16, 18, 20, 22..26]"
                        : "[9, 11, 13, 15, 17, 19, 21, 23..27]",
                    gaps.get("gapIntervals").getAsString());
            }
        }
    }

    @Test
    void highWatermarkPreservesAlreadyReservedReportsAndEmergencyTail() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        BlockingFileSystem fs = new BlockingFileSystem(new NioDiagnosticsFileSystem(), entered, release);
        DiagnosticsConfig config = DiagnosticsConfig.builder(tempDir)
            .queueCapacityEvents(6).highWatermarkEvents(4).lowWatermarkEvents(2).build();
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(config, fs, DiagnosticsClock.systemClock(), null)) {
            SessionId session = new SessionId("reserved-tail");
            sink.openWorldSession(session, new DimensionId(0), 1L);
            Assertions.assertTrue(sink.flush(3_000L));
            ActionId action = new ActionId("admitted");
            Assertions.assertTrue(sink.reserveBudget(action, 4));
            fs.armBlockOnNextWrite();
            try {
                sink.record(sampleEvent(session, null, "blocking"));
                Assertions.assertTrue(entered.await(3L, TimeUnit.SECONDS));
                for (int i = 0; i < 3; i++) {
                    sink.record(sampleEvent(session, null, "unreserved-" + i));
                }
                for (int i = 0; i < 4; i++) {
                    sink.record(DiagnosticsEvent.builder("report-" + i, "test", DiagCategory.ACTION_TRACE, DiagSeverity.INFO)
                        .sessionId(session).actionId(action).build());
                }
                sink.record(DiagnosticsEvent.builder("stop", "test", DiagCategory.TASK_LIFECYCLE, DiagSeverity.CRITICAL)
                    .sessionId(session).reasonCode("EMERGENCY_STOPPED").build());
                Assertions.assertEquals(6, sink.health().queuedEvents());
                Assertions.assertEquals(2L, sink.health().gappedEventsCount());
            } finally {
                release.countDown();
            }
            Assertions.assertTrue(sink.flush(3_000L));
            Path dir = Paths.get(sink.activeLogDirectoryPath().get());
            String timeline = DiagnosticsTestSupport.readUtf8(dir.resolve("timeline.jsonl"));
            for (int i = 0; i < 4; i++) {
                Assertions.assertTrue(timeline.contains("report-" + i));
            }
            Assertions.assertTrue(timeline.contains("EMERGENCY_STOPPED"));
            Assertions.assertEquals("[4..5]", gapNotice(dir).getAsJsonObject("details").get("gapIntervals").getAsString());
        }
    }

    @Test
    void blockedWriterBoundsLifecycleBacklogAndRecoversInLatestWorld() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(1_766_536_500_000L, 1L);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        BlockingFileSystem fs = new BlockingFileSystem(new NioDiagnosticsFileSystem(), entered, release);
        DiagnosticsConfig config = DiagnosticsConfig.builder(tempDir)
            .queueCapacityEvents(8).highWatermarkEvents(4).lowWatermarkEvents(2).faultBufferCapacity(8).build();
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(config, fs, clock, null)) {
            SessionId current = new SessionId("initial");
            sink.openWorldSession(current, new DimensionId(0), clock.epochMillis());
            Assertions.assertTrue(sink.flush(3_000L));
            fs.armBlockOnNextWrite();
            try {
                sink.record(sampleEvent(current, null, "blocking"));
                Assertions.assertTrue(entered.await(3L, TimeUnit.SECONDS));
                for (int i = 0; i < 100; i++) {
                    sink.closeWorldSession(current, "LEFT", clock.epochMillis());
                    current = new SessionId("world-" + i);
                    sink.openWorldSession(current, new DimensionId(0), clock.epochMillis());
                    sink.record(sampleEvent(current, null, "during-" + i));
                }
                Assertions.assertFalse(sink.health().canAcceptNewActions());
                Assertions.assertTrue(sink.health().queuedEvents() <= config.queueCapacityEvents());
            } finally {
                release.countDown();
            }
            Assertions.assertTrue(sink.flush(5_000L));
            Assertions.assertTrue(sink.health().canAcceptNewActions());
            Path latest = Paths.get(sink.activeLogDirectoryPath().get());
            sink.record(sampleEvent(current, null, "in-latest"));
            sink.closeWorldSession(current, "LEFT", clock.epochMillis());
            Assertions.assertTrue(sink.flush(3_000L));
            Assertions.assertTrue(new NioDiagnosticsFileSystem().listDirectories(tempDir.resolve("world-sessions")).size() < 20);
            Assertions.assertEquals("COMPLETE_WITH_GAPS", readStatus(latest).get("status").getAsString());
            Assertions.assertEquals(2L, readStatus(latest).get("gappedEventsCount").getAsLong());
            Assertions.assertEquals("[1..2]", gapNotice(latest).getAsJsonObject("details").get("gapIntervals").getAsString());
            List<JsonObject> events = DiagnosticsTestSupport.readJsonLines(latest.resolve("timeline.jsonl"));
            Assertions.assertEquals("in-latest", events.get(1).get("eventId").getAsString());
            for (JsonObject event : events) {
                Assertions.assertEquals(current.value(), event.get("sessionId").getAsString());
            }
        }
    }

    @Test
    void processShutdownDrainsWorldButNeverInventsAnActiveTaskOutcome() throws Exception {
        DiagnosticsConfig config = DiagnosticsConfig.defaults(tempDir);
        SessionId session = new SessionId("process-exit");
        TaskId task = new TaskId("active");
        Path worldDir;
        Path taskDir;
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(config)) {
            sink.openWorldSession(session, new DimensionId(0), 1L);
            sink.openTaskArchive(task, session, "test", "test", 2L);
            worldDir = Paths.get(sink.activeLogDirectoryPath().get());
            taskDir = Paths.get(sink.taskArchiveDirectoryPath(task).get());
            sink.record(sampleEvent(session, task, "last-task-event"));
            sink.record(sampleEvent(session, null, "last-world-event"));
        }
        Assertions.assertTrue(DiagnosticsTestSupport.readUtf8(worldDir.resolve("timeline.jsonl")).contains("last-world-event"));
        Assertions.assertTrue(DiagnosticsTestSupport.readUtf8(taskDir.resolve("timeline.jsonl")).contains("last-task-event"));
        Assertions.assertEquals("COMPLETE", readStatus(worldDir).get("status").getAsString());
        Assertions.assertEquals("INCOMPLETE", readStatus(taskDir).get("status").getAsString());
        Assertions.assertTrue(DiagnosticsTestSupport.readUtf8(taskDir.resolve("summary.md")).contains("不完整"));
    }

    @Test
    void shutdownDuringWriteFailureLeavesOpenMarkersForCrashScan() throws Exception {
        DiagnosticsConfig config = DiagnosticsConfig.defaults(tempDir);
        FaultInjectingFileSystem fs = new FaultInjectingFileSystem(new NioDiagnosticsFileSystem());
        SessionId session = new SessionId("fault-on-exit");
        TaskId task = new TaskId("active");
        Path worldDir;
        Path taskDir;
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(config, fs, DiagnosticsClock.systemClock(), null)) {
            sink.openWorldSession(session, new DimensionId(0), 1L);
            sink.openTaskArchive(task, session, "test", "test", 2L);
            Assertions.assertTrue(sink.flush(3_000L));
            worldDir = Paths.get(sink.activeLogDirectoryPath().get());
            taskDir = Paths.get(sink.taskArchiveDirectoryPath(task).get());
            fs.setFailWrites(true);
            sink.record(sampleEvent(session, task, "failed-task-event"));
            Assertions.assertTrue(sink.flush(3_000L));
            Assertions.assertEquals(DiagnosticsHealthState.WRITE_FAILED, sink.health().state());
        }
        Assertions.assertEquals("OPEN", readStatus(worldDir).get("status").getAsString());
        Assertions.assertEquals("OPEN", readStatus(taskDir).get("status").getAsString());
        try (BlackBoxDiagnosticsSink restarted = new BlackBoxDiagnosticsSink(config)) {
            Assertions.assertTrue(restarted.flush(3_000L));
            Assertions.assertEquals("INCOMPLETE", readStatus(worldDir).get("status").getAsString());
            Assertions.assertEquals("INCOMPLETE", readStatus(taskDir).get("status").getAsString());
        }
    }

    private static JsonObject gapNotice(Path dir) throws IOException {
        return DiagnosticsTestSupport.readJsonLines(dir.resolve("timeline.jsonl")).stream()
            .filter(line -> "DIAGNOSTICS_GAP_RECONCILED".equals(line.get("reasonCode").getAsString()))
            .findFirst().orElseThrow(AssertionError::new);
    }

    @Test
    void failedNoticeRetainsIntervalsAndOrdinaryTrafficCanRecoverAfterCooldown() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(1_766_536_600_000L, 1L);
        FaultInjectingFileSystem fs = new FaultInjectingFileSystem(new NioDiagnosticsFileSystem());
        List<DiagnosticsHealthSnapshot> alerts = new CopyOnWriteArrayList<DiagnosticsHealthSnapshot>();
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(tempDir), fs, clock, alerts::add)) {
            SessionId session = new SessionId("notice-failure");
            sink.openWorldSession(session, new DimensionId(0), clock.epochMillis());
            Assertions.assertTrue(sink.flush(3_000L));
            Path dir = Paths.get(sink.activeLogDirectoryPath().get());
            fs.failAppendOnly.set(true);
            sink.record(sampleEvent(session, null, "lost"));
            Assertions.assertTrue(sink.flush(3_000L));
            sink.requestRecoveryProbe(); // Marker and open succeed, timeline append still fails.
            Assertions.assertTrue(sink.flush(3_000L));
            Assertions.assertEquals(DiagnosticsHealthState.WRITE_FAILED, sink.health().state());
            Assertions.assertFalse(alerts.get(alerts.size() - 1).canAcceptNewActions());
            fs.failAppendOnly.set(false);
            clock.advanceMillis(2_000L);
            sink.record(sampleEvent(session, null, "after-cooldown"));
            Assertions.assertTrue(sink.flush(3_000L));
            Assertions.assertTrue(sink.health().canAcceptNewActions());
            List<JsonObject> timeline = DiagnosticsTestSupport.readJsonLines(dir.resolve("timeline.jsonl"));
            Assertions.assertEquals(3, timeline.size());
            Assertions.assertEquals("DIAGNOSTICS_GAP_RECONCILED", timeline.get(1).get("reasonCode").getAsString());
            Assertions.assertEquals("[2]", timeline.get(1).getAsJsonObject("details").get("gapIntervals").getAsString());
            Assertions.assertEquals("after-cooldown", timeline.get(2).get("eventId").getAsString());
            Assertions.assertTrue(timeline.get(1).get("sequenceNumber").getAsLong()
                < timeline.get(2).get("sequenceNumber").getAsLong());
        }
    }

    @Test
    void oversizedSingleEventCannotStrandEmptyQueueOrDisappearOnShutdown() throws Exception {
        DiagnosticsConfig config = DiagnosticsConfig.builder(tempDir)
            .maxQueuedBytes(2048L).highWatermarkBytes(1024L).build();
        SessionId session = new SessionId("oversize");
        BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(config);
        Path dir;
        try {
            sink.openWorldSession(session, new DimensionId(0), 1L);
            Assertions.assertTrue(sink.flush(3_000L));
            dir = Paths.get(sink.activeLogDirectoryPath().get());
            sink.record(DiagnosticsEvent.builder("oversize", "test", DiagCategory.PERCEPTION_EVENT, DiagSeverity.INFO)
                .sessionId(session).message(new String(new char[1100])).build());
            Assertions.assertTrue(sink.flush(3_000L));
            Assertions.assertEquals(1L, sink.health().gappedEventsCount());
            Assertions.assertTrue(sink.health().canAcceptNewActions());
        } finally {
            sink.close();
        }
        Assertions.assertEquals("COMPLETE_WITH_GAPS", readStatus(dir).get("status").getAsString());
        Assertions.assertTrue(DiagnosticsTestSupport.readUtf8(dir.resolve("timeline.jsonl"))
            .contains("DIAGNOSTICS_GAP_RECONCILED"));
        Assertions.assertFalse(sink.reserveBudget(new ActionId("after-close"), 1));
    }

    @Test
    void releaseOfSealedFaultRestoresRollingRetentionAfterTwentyTwoTasks() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(1_766_535_000_000L, 0L);
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(tempDir), new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {
            SessionId session = new SessionId("shared-name");
            TaskId protectedTask = new TaskId("shared-name");
            sink.openWorldSession(session, new DimensionId(0), clock.epochMillis());
            sink.openTaskArchive(protectedTask, session, "test", "original", clock.epochMillis());
            sink.markTaskUnresolvedFault(protectedTask, true);
            sink.closeTaskArchive(protectedTask, TaskState.CANCELLED, "STOPPED", "original", clock.epochMillis());
            Assertions.assertTrue(sink.flush(3000));
            Path original = Paths.get(sink.taskArchiveDirectoryPath(protectedTask).get());
            Path world = Paths.get(sink.activeLogDirectoryPath().get());
            Assertions.assertTrue(readStatus(original).get("unresolvedFault").getAsBoolean());
            sink.closeWorldSession(session, "reconnect", clock.epochMillis());
            SessionId next = new SessionId("next");
            sink.openWorldSession(next, new DimensionId(0), clock.epochMillis());
            for (int i = 0; i < 22; i++) {
                TaskId later = new TaskId("later-" + i);
                clock.advanceMillis(100);
                sink.openTaskArchive(later, next, "test", "later", clock.epochMillis());
                sink.closeTaskArchive(later, TaskState.SUCCEEDED, "", "", clock.epochMillis());
            }
            Assertions.assertTrue(sink.flush(5000));
            Assertions.assertFalse(readStatus(world).get("unresolvedFault").getAsBoolean());
            Assertions.assertTrue(Files.exists(original));
            sink.markTaskUnresolvedFault(protectedTask, false);
            Assertions.assertTrue(sink.flush(5000));
            Assertions.assertFalse(Files.exists(original));
            sink.markTaskUnresolvedFault(protectedTask, false);
            Assertions.assertTrue(sink.flush(3000));
            Assertions.assertFalse(Files.exists(original), "A late duplicate release must not recreate an archive");
        }
    }

    @Test
    void markerChangePreservesTimelineSummaryAndArchiveIdentityEvenWhenWritesFail() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(1_766_535_000_000L, 0L);
        FaultInjectingFileSystem fs = new FaultInjectingFileSystem(new NioDiagnosticsFileSystem());
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(tempDir), fs, clock, DiagnosticsHealthListener.noop())) {
            SessionId session = new SessionId("original-world");
            TaskId task = new TaskId("sealed");
            sink.openWorldSession(session, new DimensionId(0), clock.epochMillis());
            sink.openTaskArchive(task, session, "test", "original", clock.epochMillis());
            sink.markTaskUnresolvedFault(task, true);
            sink.markTaskUnresolvedFault(task, false);
            sink.closeTaskArchive(task, TaskState.FAILED, "FAILED", "original", clock.epochMillis());
            Assertions.assertTrue(sink.flush(3000));
            Path dir = Paths.get(sink.taskArchiveDirectoryPath(task).get());
            JsonObject initial = readStatus(dir);
            Assertions.assertFalse(initial.get("unresolvedFault").getAsBoolean());
            byte[] timeline = Files.readAllBytes(dir.resolve("timeline.jsonl"));
            byte[] summary = Files.readAllBytes(dir.resolve("summary.md"));
            sink.markTaskUnresolvedFault(task, true);
            Assertions.assertTrue(sink.flush(3000));
            Assertions.assertTrue(readStatus(dir).get("unresolvedFault").getAsBoolean());
            fs.setFailWrites(true);
            sink.markTaskUnresolvedFault(task, false);
            Assertions.assertTrue(sink.flush(3000));
            Assertions.assertEquals(DiagnosticsHealthState.WRITE_FAILED, sink.health().state());
            Assertions.assertTrue(readStatus(dir).get("unresolvedFault").getAsBoolean());
            fs.setFailWrites(false);
            sink.requestRecoveryProbe();
            Assertions.assertTrue(sink.flush(3000));
            Assertions.assertTrue(sink.health().canAcceptNewActions());
            Assertions.assertEquals(initial, readStatus(dir));
            Assertions.assertArrayEquals(timeline, Files.readAllBytes(dir.resolve("timeline.jsonl")));
            Assertions.assertArrayEquals(summary, Files.readAllBytes(dir.resolve("summary.md")));
        }
    }

    @Test
    void lateReleaseNeverUpdatesAReplacedOrInterruptedArchive() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(1_766_535_000_000L, 0L);
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(tempDir), new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {
            SessionId session = new SessionId("origin");
            TaskId first = new TaskId("sealed");
            TaskId second = new TaskId("interrupted");
            sink.openWorldSession(session, new DimensionId(0), clock.epochMillis());
            sink.openTaskArchive(first, session, "test", "", clock.epochMillis());
            sink.markTaskUnresolvedFault(first, true);
            sink.closeTaskArchive(first, TaskState.CANCELLED, "STOP", "", clock.epochMillis());
            sink.openTaskArchive(second, session, "test", "", clock.epochMillis());
            sink.closeWorldSession(session, "end", clock.epochMillis());
            Assertions.assertTrue(sink.flush(3000));
            Path sealed = Paths.get(sink.taskArchiveDirectoryPath(first).get());
            Path interrupted = Paths.get(sink.taskArchiveDirectoryPath(second).get());
            JsonObject replaced = readStatus(sealed);
            replaced.addProperty("parentSessionId", "replaced");
            Files.write(sealed.resolve(ArchiveRetentionManager.STATUS_FILE_NAME),
                replaced.toString().getBytes(StandardCharsets.UTF_8));
            sink.markTaskUnresolvedFault(first, false);
            sink.markTaskUnresolvedFault(second, false);
            Assertions.assertTrue(sink.flush(3000));
            Assertions.assertEquals(replaced, readStatus(sealed));
            Assertions.assertEquals("INCOMPLETE", readStatus(interrupted).get("status").getAsString());
            Assertions.assertTrue(readStatus(interrupted).get("unresolvedFault").getAsBoolean());
        }
    }

    private static DiagnosticsEvent sampleEvent(SessionId session, TaskId task, String id) {
        return DiagnosticsEvent.builder(id, "test", DiagCategory.PERCEPTION_EVENT, DiagSeverity.INFO)
            .sessionId(session).taskId(task).reasonCode("SAMPLE").build();
    }

    private static JsonObject readStatus(Path dir) throws IOException {
        return new JsonParser().parse(DiagnosticsTestSupport.readUtf8(
            dir.resolve(ArchiveRetentionManager.STATUS_FILE_NAME))).getAsJsonObject();
    }

    private static final class FaultInjectingFileSystem implements DiagnosticsFileSystem {

        private final DiagnosticsFileSystem delegate;
        private final AtomicBoolean failWrites = new AtomicBoolean(false);
        private final AtomicBoolean failAppendOnly = new AtomicBoolean(false);

        private FaultInjectingFileSystem(DiagnosticsFileSystem delegate) {
            this.delegate = delegate;
        }

        void setFailWrites(boolean fail) {
            failWrites.set(fail);
        }

        private void checkFail() throws IOException {
            if (failWrites.get()) {
                throw new IOException("Simulated disk full");
            }
        }

        @Override
        public void createDirectories(Path directory) throws IOException {
            checkFail();
            delegate.createDirectories(directory);
        }

        @Override
        public OutputStream openAppend(Path file) throws IOException {
            checkFail();
            final OutputStream raw = delegate.openAppend(file);
            return new OutputStream() {

                @Override
                public void write(int b) throws IOException {
                    checkFail();
                    raw.write(b);
                }

                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                    checkFail();
                    if (failAppendOnly.get()) {
                        throw new IOException("Simulated append failure");
                    }
                    raw.write(b, off, len);
                }

                @Override
                public void flush() throws IOException {
                    checkFail();
                    raw.flush();
                }

                @Override
                public void close() throws IOException {
                    raw.close();
                }
            };
        }

        @Override
        public void writeBytes(Path file, byte[] content) throws IOException {
            checkFail();
            delegate.writeBytes(file, content);
        }

        @Override
        public byte[] readBytes(Path file) throws IOException {
            return delegate.readBytes(file);
        }

        @Override
        public boolean exists(Path path) {
            return delegate.exists(path);
        }

        @Override
        public boolean isDirectory(Path path) {
            return delegate.isDirectory(path);
        }

        @Override
        public List<Path> listDirectories(Path parent) throws IOException {
            return delegate.listDirectories(parent);
        }

        @Override
        public long directorySizeBytes(Path directory) throws IOException {
            return delegate.directorySizeBytes(directory);
        }

        @Override
        public void deleteRecursively(Path directory) throws IOException {
            checkFail();
            delegate.deleteRecursively(directory);
        }
    }

    private static final class BlockingFileSystem implements DiagnosticsFileSystem {

        private final DiagnosticsFileSystem delegate;
        private final CountDownLatch enteredLatch;
        private final CountDownLatch releaseLatch;
        private final AtomicBoolean blockNextWrite = new AtomicBoolean(false);

        private BlockingFileSystem(
            DiagnosticsFileSystem delegate,
            CountDownLatch enteredLatch,
            CountDownLatch releaseLatch) {
            this.delegate = delegate;
            this.enteredLatch = enteredLatch;
            this.releaseLatch = releaseLatch;
        }

        void armBlockOnNextWrite() {
            blockNextWrite.set(true);
        }

        private void maybeBlock() {
            if (blockNextWrite.compareAndSet(true, false)) {
                enteredLatch.countDown();
                try {
                    releaseLatch.await(5L, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        @Override
        public void createDirectories(Path directory) throws IOException {
            delegate.createDirectories(directory);
        }

        @Override
        public OutputStream openAppend(Path file) throws IOException {
            final OutputStream raw = delegate.openAppend(file);
            return new OutputStream() {

                @Override
                public void write(int b) throws IOException {
                    maybeBlock();
                    raw.write(b);
                }

                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                    maybeBlock();
                    raw.write(b, off, len);
                }

                @Override
                public void flush() throws IOException {
                    maybeBlock();
                    raw.flush();
                }

                @Override
                public void close() throws IOException {
                    raw.close();
                }
            };
        }

        @Override
        public void writeBytes(Path file, byte[] content) throws IOException {
            delegate.writeBytes(file, content);
        }

        @Override
        public byte[] readBytes(Path file) throws IOException {
            return delegate.readBytes(file);
        }

        @Override
        public boolean exists(Path path) {
            return delegate.exists(path);
        }

        @Override
        public boolean isDirectory(Path path) {
            return delegate.isDirectory(path);
        }

        @Override
        public List<Path> listDirectories(Path parent) throws IOException {
            return delegate.listDirectories(parent);
        }

        @Override
        public long directorySizeBytes(Path directory) throws IOException {
            return delegate.directorySizeBytes(directory);
        }

        @Override
        public void deleteRecursively(Path directory) throws IOException {
            delegate.deleteRecursively(directory);
        }
    }
}
