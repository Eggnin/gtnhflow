package com.gtnhflow.platform.diagnostics;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonObject;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.service.SessionLifecycleListener;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Acceptance tests for U02 and SessionLifecycleListener contract:
 * <ul>
 *   <li>Credentials, session/auth tokens, and player chat content are strictly excluded from
 *       {@code timeline.jsonl}, compressed snapshots, and {@code summary.md}.</li>
 *   <li>Raw world coordinates are preserved verbatim on local disk (no coordinate obfuscation).</li>
 *   <li>Directory names sanitize unsafe characters and never leak server/free text or allow path traversal.</li>
 *   <li>{@link SessionLifecycleListener} transitions cleanly open/close world-session archives.</li>
 * </ul>
 */
final class DiagnosticsU02PrivacyAndLayoutTest {

    @TempDir
    Path tempDir;

    @Test
    void excludesCredentialsAndChatWhilePreservingRawCoordinatesLocally() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(
            1_766_537_000_000L, 70_000_000_000L);
        DiagnosticsConfig config = DiagnosticsConfig.defaults(tempDir);

        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            config, new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {

            // Verify SessionLifecycleListener integration
            SessionLifecycleListener listener = sink;
            SessionId sessionId = new SessionId("../unsafe/server:sess-u02");
            listener.onSessionStarted(sessionId, new DimensionId(-1), clock.epochMillis());

            TaskId taskId = new TaskId("task/../u02");
            sink.openTaskArchive(taskId, sessionId, "test-plugin", "坐标与隐私边界核验", clock.epochMillis());

            Map<String, String> mixedDetails = new LinkedHashMap<String, String>();
            mixedDetails.put("accessToken", "SUPER_SECRET_TOKEN_XYZ");
            mixedDetails.put("playerChat", "private chat secret message");
            mixedDetails.put("password", "hunter2");
            mixedDetails.put("authorized", "true");
            mixedDetails.put("targetCoords", "(-1234, 72, 5678)");

            sink.record(DiagnosticsEvent.builder(
                "evt-u02-1",
                "platform-runtime",
                DiagCategory.UI_ACTION,
                DiagSeverity.INFO)
                .epochMillis(clock.epochMillis())
                .sessionId(sessionId)
                .dimensionId(new DimensionId(-1))
                .taskId(taskId)
                .reasonCode("UI_CLICK")
                .message("调试信息 Bearer ABCDEF123456 位于 (-1234, 72, 5678)")
                .details(mixedDetails)
                .build());

            SnapshotStamp stamp = DiagnosticsTestSupport.sampleStamp(sessionId, clock.monotonicNanos(), 55L);
            TargetRef target = DiagnosticsTestSupport.sampleTarget(sessionId, -1234, 72, 5678);
            Map<String, String> snapMeta = new LinkedHashMap<String, String>();
            snapMeta.put("chatMessage", "do not record player chat");
            snapMeta.put("sessionToken", "TOKEN_MUST_NOT_APPEAR");
            snapMeta.put("captureReason", "raw-coord-check");

            sink.submitSnapshot(FieldSnapshotRequest.builder("snap-u02", stamp, "MANUAL_CHECK")
                .taskId(taskId)
                .targetRef(target)
                .playerState(DiagnosticsTestSupport.samplePlayerState(-1230, 72, 5670))
                .topology(DiagnosticsTestSupport.sampleTopology(stamp, 5))
                .captureDurationNanos(800_000L)
                .metadata(snapMeta)
                .build());

            sink.closeTaskArchive(taskId, TaskState.SUCCEEDED, "", "核验完成", clock.epochMillis() + 100L);
            listener.onSessionInvalidated(sessionId, "PLAYER_DISCONNECTED", clock.epochMillis() + 200L);

            Assertions.assertTrue(sink.flush(3_000L));

            // Directory path safety: must stay strictly inside tempDir/sessions and tempDir/world-sessions
            Path taskDir = Paths.get(sink.taskArchiveDirectoryPath(taskId).orElseThrow(AssertionError::new));
            Assertions.assertTrue(taskDir.startsWith(tempDir.resolve("sessions")),
                "Task archive path must never escape sessions/ directory: " + taskDir);

            // After session invalidation, activeLogDirectoryPath falls back to root directory
            Assertions.assertEquals(
                tempDir.toAbsolutePath().normalize().toString(),
                sink.activeLogDirectoryPath().orElseThrow(AssertionError::new));

            String timelineText = DiagnosticsTestSupport.readUtf8(taskDir.resolve("timeline.jsonl"));
            String summaryText = DiagnosticsTestSupport.readUtf8(taskDir.resolve("summary.md"));
            String snapText = DiagnosticsTestSupport.readGzipText(taskDir.resolve("snapshots/snap-u02.json.gz"));

            // Credentials and chat MUST NOT appear anywhere on disk
            String combined = timelineText + "\n" + summaryText + "\n" + snapText;
            Assertions.assertFalse(combined.contains("SUPER_SECRET_TOKEN_XYZ"));
            Assertions.assertFalse(combined.contains("private chat secret message"));
            Assertions.assertFalse(combined.contains("hunter2"));
            Assertions.assertFalse(combined.contains("ABCDEF123456"));
            Assertions.assertFalse(combined.contains("do not record player chat"));
            Assertions.assertFalse(combined.contains("TOKEN_MUST_NOT_APPEAR"));

            // Platform authorization metadata MUST still be retained
            Assertions.assertTrue(timelineText.contains("\"authorized\":\"true\""));

            // Raw coordinates MUST be preserved verbatim (no obfuscation/shifting)
            JsonObject snapJson = DiagnosticsTestSupport.readGzipJson(taskDir.resolve("snapshots/snap-u02.json.gz"));
            JsonObject targetPos = snapJson.getAsJsonObject("targetRef").getAsJsonObject("position");
            Assertions.assertEquals(-1234, targetPos.get("x").getAsInt());
            Assertions.assertEquals(72, targetPos.get("y").getAsInt());
            Assertions.assertEquals(5678, targetPos.get("z").getAsInt());

            JsonObject playerPos = snapJson.getAsJsonObject("playerState").getAsJsonObject("blockPosition");
            Assertions.assertEquals(-1230, playerPos.get("x").getAsInt());
            Assertions.assertEquals(72, playerPos.get("y").getAsInt());
            Assertions.assertEquals(5670, playerPos.get("z").getAsInt());
            Assertions.assertTrue(Files.exists(taskDir.resolve("summary.md")));
        }
    }
}
