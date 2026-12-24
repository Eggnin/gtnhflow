package com.gtnhflow.platform.diagnostics;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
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
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.service.SessionLifecycleListener;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Acceptance tests for U02 and SessionLifecycleListener contract:
 * <ul>
 *   <li>All reported diagnostic fields — including troubleshooting keys containing substrings like
 *       {@code permitToken}, {@code holderTokenId}, {@code authorizationState}, or {@code chatOverlayMode}
 *       — are persisted verbatim to local disk without destructive substring redaction.</li>
 *   <li>Raw world coordinates are preserved verbatim on local disk (no coordinate obfuscation).</li>
 *   <li>Directory and snapshot filenames sanitize unsafe characters and block path traversal.</li>
 *   <li>{@link SessionLifecycleListener} transitions cleanly open/close world-session archives.</li>
 * </ul>
 */
final class DiagnosticsU02PrivacyAndLayoutTest {

    @TempDir
    Path tempDir;

    @Test
    void snapshotsKeepItemAndFluidHashesWithoutCopyingArbitraryTagTextToDisk() throws Exception {
        SessionId session = new SessionId("session");
        SnapshotStamp stamp = DiagnosticsTestSupport.sampleStamp(session, 1L, 1L);
        TargetRef target = DiagnosticsTestSupport.sampleTarget(session, 1, 64, 2);
        ItemKey item = new ItemKey("test:item", 0, new NbtDigest("item-hash", "PRIVATE_ITEM_TEXT"));
        FluidKey fluid = new FluidKey("test:fluid", new NbtDigest("fluid-hash", "PRIVATE_FLUID_TEXT"));
        ContainerInventorySnapshot inventory = new ContainerInventorySnapshot(target, stamp, false,
            Collections.singletonList(SlotSnapshot.occupied(0, item, 1)),
            Collections.singletonList(FluidSlotSnapshot.occupied(0, fluid, 1, 8)));
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(DiagnosticsConfig.defaults(tempDir))) {
            sink.openWorldSession(session, target.dimensionId(), 1000L);
            sink.submitSnapshot(FieldSnapshotRequest.builder("field", stamp, "test")
                .knownInventories(Collections.singletonList(inventory)).build());
            Assertions.assertTrue(sink.flush(3000));
            String json = DiagnosticsTestSupport.readGzipText(
                Paths.get(sink.activeLogDirectoryPath().get()).resolve("snapshots/field.json.gz"));
            Assertions.assertTrue(json.contains("item-hash"));
            Assertions.assertTrue(json.contains("fluid-hash"));
            Assertions.assertFalse(json.contains("canonicalPayload"));
            Assertions.assertFalse(json.contains("PRIVATE_"));
            Assertions.assertEquals("PRIVATE_ITEM_TEXT", item.equivalenceNbt().get().canonicalPayload());
        }
    }

    @Test
    void preservesAllDiagnosticFieldsAndRawCoordinatesVerbatimWhileSanitizingPaths() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(
            1_766_537_000_000L, 70_000_000_000L);
        DiagnosticsConfig config = DiagnosticsConfig.defaults(tempDir);

        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            config, new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {

            // Verify SessionLifecycleListener integration with unsafe path characters in IDs
            SessionLifecycleListener listener = sink;
            SessionId sessionId = new SessionId("../unsafe/server:sess-u02");
            listener.onSessionStarted(sessionId, new DimensionId(-1), clock.epochMillis());

            TaskId taskId = new TaskId("task/../u02");
            sink.openTaskArchive(taskId, sessionId, "test-plugin", "原始坐标与诊断字段原样落盘核验", clock.epochMillis());

            // Key platform troubleshooting fields containing "token", "auth", "chat" substrings MUST NOT be dropped
            Map<String, String> diagnosticDetails = new LinkedHashMap<String, String>();
            diagnosticDetails.put("permitToken", "permit-abc-001");
            diagnosticDetails.put("holderTokenId", "lock-holder-42");
            diagnosticDetails.put("authorizationState", "ALLOW_READ_WRITE");
            diagnosticDetails.put("chatOverlayMode", "DISABLED");
            diagnosticDetails.put("targetCoords", "(-1234, 72, 5678)");

            sink.record(DiagnosticsEvent.builder(
                "evt-u02-1",
                "platform-runtime",
                DiagCategory.ACTION_TRACE,
                DiagSeverity.INFO)
                .epochMillis(clock.epochMillis())
                .sessionId(sessionId)
                .dimensionId(new DimensionId(-1))
                .taskId(taskId)
                .reasonCode("PERMIT_ISSUED")
                .message("签发许可 permitToken=permit-abc-001 位于 (-1234, 72, 5678)")
                .details(diagnosticDetails)
                .build());

            SnapshotStamp stamp = DiagnosticsTestSupport.sampleStamp(sessionId, clock.monotonicNanos(), 55L);
            TargetRef target = DiagnosticsTestSupport.sampleTarget(sessionId, -1234, 72, 5678);
            Map<String, String> snapMeta = new LinkedHashMap<String, String>();
            snapMeta.put("permitToken", "permit-abc-001");
            snapMeta.put("holderTokenId", "lock-holder-42");
            snapMeta.put("captureReason", "raw-coord-check");

            TargetTelemetrySnapshot telemetry = new TargetTelemetrySnapshot(
                target,
                stamp,
                EvidenceValue.known(Boolean.TRUE),
                EvidenceValue.known(Boolean.TRUE),
                EvidenceValue.known(Boolean.FALSE),
                EvidenceValue.known(Boolean.TRUE),
                EvidenceValue.unknown("no energy"),
                EvidenceValue.unknown("no capacity"),
                EvidenceValue.notApplicable("idle"),
                EvidenceValue.notApplicable("idle"),
                Collections.singletonMap("holderTokenId", EvidenceValue.known("lock-holder-42")));

            sink.submitSnapshot(FieldSnapshotRequest.builder("../snap:u02", stamp, "MANUAL_CHECK")
                .taskId(taskId)
                .targetRef(target)
                .playerState(DiagnosticsTestSupport.samplePlayerState(-1230, 72, 5670))
                .targetTelemetries(Collections.singletonList(telemetry))
                .topology(DiagnosticsTestSupport.sampleTopology(stamp, 5))
                .captureDurationNanos(800_000L)
                .metadata(snapMeta)
                .build());

            sink.closeTaskArchive(taskId, TaskState.SUCCEEDED, "", "核验完成", clock.epochMillis() + 100L);
            listener.onSessionInvalidated(sessionId, "PLAYER_DISCONNECTED", clock.epochMillis() + 200L);

            Assertions.assertTrue(sink.flush(3_000L));

            // Directory and snapshot path safety: must stay strictly inside tempDir/sessions and snapshots/
            Path taskDir = Paths.get(sink.taskArchiveDirectoryPath(taskId).orElseThrow(AssertionError::new));
            Assertions.assertTrue(taskDir.startsWith(tempDir.resolve("sessions")),
                "Task archive path must never escape sessions/ directory: " + taskDir);
            Path sanitizedSnapFile = taskDir.resolve("snapshots/__snap_u02.json.gz");
            Assertions.assertTrue(Files.exists(sanitizedSnapFile),
                "Snapshot filename must be safely sanitized inside snapshots/");

            // After session invalidation, activeLogDirectoryPath falls back to root directory
            Assertions.assertEquals(
                tempDir.toAbsolutePath().normalize().toString(),
                sink.activeLogDirectoryPath().orElseThrow(AssertionError::new));

            String timelineText = DiagnosticsTestSupport.readUtf8(taskDir.resolve("timeline.jsonl"));
            String summaryText = DiagnosticsTestSupport.readUtf8(taskDir.resolve("summary.md"));
            JsonObject snapJson = DiagnosticsTestSupport.readGzipJson(sanitizedSnapFile);

            // All diagnostic fields must be preserved verbatim (no substring-based stripping)
            Assertions.assertTrue(timelineText.contains("\"permitToken\":\"permit-abc-001\""));
            Assertions.assertTrue(timelineText.contains("\"holderTokenId\":\"lock-holder-42\""));
            Assertions.assertTrue(timelineText.contains("\"authorizationState\":\"ALLOW_READ_WRITE\""));
            Assertions.assertTrue(timelineText.contains("\"chatOverlayMode\":\"DISABLED\""));
            Assertions.assertTrue(timelineText.contains("permitToken=permit-abc-001"));
            Assertions.assertFalse(timelineText.contains("_excludedSensitiveFieldCount"));
            Assertions.assertFalse(timelineText.contains("[EXCLUDED]"));

            JsonObject serializedMeta = snapJson.getAsJsonObject("metadata");
            Assertions.assertEquals("permit-abc-001", serializedMeta.get("permitToken").getAsString());
            Assertions.assertEquals("lock-holder-42", serializedMeta.get("holderTokenId").getAsString());

            JsonObject serializedTelemetryAttrs = snapJson.getAsJsonArray("targetTelemetries")
                .get(0).getAsJsonObject()
                .getAsJsonObject("attributes");
            Assertions.assertEquals(
                "lock-holder-42",
                serializedTelemetryAttrs.getAsJsonObject("holderTokenId").get("value").getAsString());

            // Raw coordinates MUST be preserved verbatim (no obfuscation/shifting)
            JsonObject targetPos = snapJson.getAsJsonObject("targetRef").getAsJsonObject("position");
            Assertions.assertEquals(-1234, targetPos.get("x").getAsInt());
            Assertions.assertEquals(72, targetPos.get("y").getAsInt());
            Assertions.assertEquals(5678, targetPos.get("z").getAsInt());

            JsonObject playerPos = snapJson.getAsJsonObject("playerState").getAsJsonObject("blockPosition");
            Assertions.assertEquals(-1230, playerPos.get("x").getAsInt());
            Assertions.assertEquals(72, playerPos.get("y").getAsInt());
            Assertions.assertEquals(5670, playerPos.get("z").getAsInt());
            Assertions.assertTrue(Files.exists(taskDir.resolve("summary.md")));
            Assertions.assertTrue(summaryText.contains("permitToken=permit-abc-001"));
        }
    }
}
