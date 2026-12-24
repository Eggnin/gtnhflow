package com.gtnhflow.platform.diagnostics;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonObject;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Acceptance tests for D01:
 * <ul>
 *   <li>Pre-task planning/interaction failures go to {@code world-sessions/<time>_<SessionId>/timeline.jsonl}.</li>
 *   <li>Primary decisive failure in a task is locked in {@code sessions/<time>_<TaskId>/summary.md}
 *       and never overwritten by secondary close-window/cleanup errors.</li>
 *   <li>Late receipts after a task archive is sealed go to the active world-session timeline without
 *       modifying the sealed task's conclusion.</li>
 * </ul>
 */
final class DiagnosticsD01WorldAndSummaryTest {

    @TempDir
    Path tempDir;

    @Test
    void preTaskPlanningFailureRecordedInWorldSessionTimeline() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(
            1_766_534_400_000L, 1_000_000_000L);
        DiagnosticsConfig config = DiagnosticsConfig.defaults(tempDir);

        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            config, new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {

            SessionId sessionId = new SessionId("world-sess-01");
            DimensionId dim = new DimensionId(0);
            sink.openWorldSession(sessionId, dim, clock.epochMillis());

            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("gateId", "G02");
            details.put("targetPos", "(120, 65, -40)");
            sink.record(DiagnosticsEvent.builder(
                "evt-pre-plan-fail",
                "platform-runtime",
                DiagCategory.GATE_REJECT,
                DiagSeverity.WARN)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(42L)
                .sessionId(sessionId)
                .dimensionId(dim)
                .reasonCode("ACCESS_DENIED_READ_ONLY")
                .message("下单前校验失败：目标容器位于只读区域")
                .details(details)
                .build());

            Assertions.assertTrue(sink.flush(3_000L));

            Path worldDir = Paths.get(sink.activeLogDirectoryPath().orElseThrow(AssertionError::new));
            Assertions.assertEquals("world-sessions", worldDir.getParent().getFileName().toString());
            Assertions.assertTrue(worldDir.getFileName().toString().endsWith("_world-sess-01"));

            Path timeline = worldDir.resolve("timeline.jsonl");
            Assertions.assertTrue(Files.exists(timeline));

            List<JsonObject> lines = DiagnosticsTestSupport.readJsonLines(timeline);
            boolean foundPrePlanEvent = false;
            for (JsonObject obj : lines) {
                if ("evt-pre-plan-fail".equals(obj.get("eventId").getAsString())) {
                    foundPrePlanEvent = true;
                    Assertions.assertEquals("GATE_REJECT", obj.get("category").getAsString());
                    Assertions.assertEquals("ACCESS_DENIED_READ_ONLY", obj.get("reasonCode").getAsString());
                    Assertions.assertEquals(42L, obj.get("clientTick").getAsLong());
                }
            }
            Assertions.assertTrue(foundPrePlanEvent, "Pre-task failure must be persisted in world-session timeline");
        }
    }

    @Test
    void primaryFailureLockedInSummaryDespiteSecondaryCleanupException() throws Exception {
        DiagnosticsTestSupport.MutableClock clock = new DiagnosticsTestSupport.MutableClock(
            1_766_534_500_000L, 2_000_000_000L);
        DiagnosticsConfig config = DiagnosticsConfig.defaults(tempDir);

        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(
            config, new NioDiagnosticsFileSystem(), clock, DiagnosticsHealthListener.noop())) {

            SessionId sessionId = new SessionId("world-sess-02");
            TaskId taskId = new TaskId("task-001");
            sink.openWorldSession(sessionId, new DimensionId(0), clock.epochMillis());
            sink.openTaskArchive(taskId, sessionId, "test-plugin", "搬运目标容器物料", clock.epochMillis());

            // Transient deferral earlier (should be skipped in favor of true decisive failure)
            sink.record(DiagnosticsEvent.builder(
                "evt-1-stale",
                "platform-runtime",
                DiagCategory.GATE_REJECT,
                DiagSeverity.INFO)
                .epochMillis(clock.epochMillis())
                .clientTick(10L)
                .sessionId(sessionId)
                .taskId(taskId)
                .reasonCode("EVIDENCE_STALE")
                .message("遥测过期，派生只读探测")
                .build());

            // First decisive failure: all 6 faces obstructed (player layout issue)
            Map<String, String> primaryDetails = new LinkedHashMap<String, String>();
            primaryDetails.put("gateId", "G05");
            primaryDetails.put("blockedFaces", "UP,DOWN,NORTH,SOUTH,EAST,WEST");
            sink.record(DiagnosticsEvent.builder(
                "evt-2-primary",
                "platform-motor",
                DiagCategory.NAV_TRACE,
                DiagSeverity.ERROR)
                .epochMillis(clock.epochMillis() + 50L)
                .clientTick(12L)
                .sessionId(sessionId)
                .taskId(taskId)
                .reasonCode("ALL_FACES_OBSTRUCTED")
                .message("目标方块 6 面均被管道遮挡，无法可达")
                .details(primaryDetails)
                .build());

            // Secondary teardown exception during window close (must NOT overwrite primary cause!)
            Map<String, String> secDetails = new LinkedHashMap<String, String>();
            secDetails.put("phase", "CLEANUP");
            sink.record(DiagnosticsEvent.builder(
                "evt-3-cleanup-err",
                "platform-motor",
                DiagCategory.UNCAUGHT_ERROR,
                DiagSeverity.ERROR)
                .epochMillis(clock.epochMillis() + 120L)
                .clientTick(14L)
                .sessionId(sessionId)
                .taskId(taskId)
                .correlatedEventId("evt-2-primary")
                .reasonCode("CLOSE_WINDOW_FAILED")
                .message("收尾关窗时窗口句柄已失效")
                .details(secDetails)
                .build());

            // Even if caller passes the secondary code at closeTaskArchive, analyzer locks onto primary!
            sink.closeTaskArchive(
                taskId,
                TaskState.FAILED,
                "CLOSE_WINDOW_FAILED",
                "收尾关窗异常",
                clock.epochMillis() + 200L);

            Assertions.assertTrue(sink.flush(3_000L));

            Path taskDir = Paths.get(sink.taskArchiveDirectoryPath(taskId).orElseThrow(AssertionError::new));
            Assertions.assertEquals("sessions", taskDir.getParent().getFileName().toString());
            Path summaryFile = taskDir.resolve("summary.md");
            Assertions.assertTrue(Files.exists(summaryFile));

            String summary = DiagnosticsTestSupport.readUtf8(summaryFile);
            Assertions.assertTrue(summary.contains("[玩家环境/摆法问题]"), "Must classify as player environment issue");
            Assertions.assertTrue(summary.contains("ALL_FACES_OBSTRUCTED"), "Must lock primary reason code");
            Assertions.assertTrue(summary.contains("evt-2-primary"), "Must reference primary event ID");
            Assertions.assertTrue(summary.contains("后续次生异常"), "Must isolate secondary cleanup exception");
            Assertions.assertTrue(summary.contains("evt-3-cleanup-err"), "Secondary event must still be listed separately");

            // Late receipt after task archive is sealed must NOT rewrite sealed task archive
            long sealedSummarySize = Files.size(summaryFile);
            List<JsonObject> sealedTaskEventsBefore = DiagnosticsTestSupport.readJsonLines(
                taskDir.resolve("timeline.jsonl"));

            sink.record(DiagnosticsEvent.builder(
                "evt-4-late-receipt",
                "platform-motor",
                DiagCategory.ACTION_TRACE,
                DiagSeverity.WARN)
                .epochMillis(clock.epochMillis() + 500L)
                .clientTick(25L)
                .sessionId(sessionId)
                .taskId(taskId)
                .actionId(new ActionId("act-99"))
                .reasonCode("LATE_RECEIPT_AFTER_SEAL")
                .message("已封存任务的迟到网络回执")
                .build());

            Assertions.assertTrue(sink.flush(3_000L));

            Assertions.assertEquals(sealedSummarySize, Files.size(summaryFile), "Sealed summary.md must remain immutable");
            Assertions.assertEquals(
                sealedTaskEventsBefore.size(),
                DiagnosticsTestSupport.readJsonLines(taskDir.resolve("timeline.jsonl")).size(),
                "Sealed task timeline must not be modified by late receipts");

            Path worldTimeline = Paths.get(sink.activeLogDirectoryPath().orElseThrow(AssertionError::new))
                .resolve("timeline.jsonl");
            List<JsonObject> worldLines = DiagnosticsTestSupport.readJsonLines(worldTimeline);
            boolean foundLateInWorld = false;
            for (JsonObject obj : worldLines) {
                if ("evt-4-late-receipt".equals(obj.get("eventId").getAsString())) {
                    foundLateInWorld = true;
                    Assertions.assertTrue(obj.get("lateReceiptForSealedTask").getAsBoolean());
                    Assertions.assertEquals("task-001", obj.get("taskId").getAsString());
                    Assertions.assertEquals("act-99", obj.get("actionId").getAsString());
                }
            }
            Assertions.assertTrue(foundLateInWorld, "Late receipt must be appended to current world-session timeline");
        }
    }

    @Test
    void rootCauseClassifierCoversAllSixCanonicalBucketsAndNeverBlamesUnresolvedMutation() {
        RootCauseAnalyzer analyzer = new RootCauseAnalyzer();

        Assertions.assertEquals(
            RootCauseBucket.PLAYER_ENVIRONMENT,
            analyzer.classify(DiagCategory.GATE_REJECT, "NAV_ALL_FACES_BLOCKED", Collections.<String, String>emptyMap(), ""));
        Assertions.assertEquals(
            RootCauseBucket.MACHINE_FAULT,
            analyzer.classify(DiagCategory.PERCEPTION_EVENT, "DEVICE_FAULT", Collections.<String, String>emptyMap(), ""));
        Assertions.assertEquals(
            RootCauseBucket.EXTERNAL_INTERFERENCE,
            analyzer.classify(DiagCategory.EXTERNAL_MUTATION, "EXTERNAL_INVENTORY_MUTATION", Collections.<String, String>emptyMap(), ""));
        Assertions.assertEquals(
            RootCauseBucket.OUT_OF_WHITELIST,
            analyzer.classify(DiagCategory.GATE_REJECT, "ACTION_UNSUPPORTED", Collections.<String, String>emptyMap(), ""));
        Assertions.assertEquals(
            RootCauseBucket.INTERNAL_MOD_ERROR,
            analyzer.classify(DiagCategory.UNCAUGHT_ERROR, "GATE_RULE_EXCEPTION", Collections.<String, String>emptyMap(), ""));
        // Spec §2: MUTATION_UNRESOLVED must be [待确认], never arbitrarily blaming external pipes
        Assertions.assertEquals(
            RootCauseBucket.TO_BE_CONFIRMED,
            analyzer.classify(DiagCategory.CONTAINER_OP, "MUTATION_UNRESOLVED", Collections.<String, String>emptyMap(), ""));
    }

    @Test
    void gateG03ResourceBusyAndG02DiagnosticsDegradedAreNotMisclassifiedAndCauseCategoryDrivesAttribution() {
        RootCauseAnalyzer analyzer = new RootCauseAnalyzer();

        // G03 is resource lock contention / unresolved effect — MUST NOT be misclassified as OUT_OF_WHITELIST
        Map<String, String> g03Details = Collections.singletonMap("gateId", "G03");
        Assertions.assertEquals(
            RootCauseBucket.TO_BE_CONFIRMED,
            analyzer.classify(DiagCategory.GATE_REJECT, "RESOURCE_BUSY", g03Details, "资源锁冲突"));
        Assertions.assertEquals(
            RootCauseBucket.TO_BE_CONFIRMED,
            analyzer.classify(DiagCategory.GATE_REJECT, "UNRESOLVED_EFFECT", g03Details, "资源存在未决限制"));

        // G02 covers diagnostics health, authorization, and whitelist — DIAGNOSTICS_DEGRADED MUST NOT be PLAYER_ENVIRONMENT
        Map<String, String> g02Details = Collections.singletonMap("gateId", "G02");
        Assertions.assertEquals(
            RootCauseBucket.TO_BE_CONFIRMED,
            analyzer.classify(DiagCategory.GATE_REJECT, "DIAGNOSTICS_DEGRADED", g02Details, "诊断管道降级"));
        Assertions.assertEquals(
            RootCauseBucket.PLAYER_ENVIRONMENT,
            analyzer.classify(DiagCategory.GATE_REJECT, "ACCESS_DENIED", g02Details, "缺少目标授权"));
        Assertions.assertEquals(
            RootCauseBucket.OUT_OF_WHITELIST,
            analyzer.classify(DiagCategory.GATE_REJECT, "ACTION_UNSUPPORTED", g02Details, "动作未在白名单注册"));

        // G05 plugin rules drive attribution via explicit causeCategory without domain-specific words in base layer
        Map<String, String> g05MachineFault = new LinkedHashMap<String, String>();
        g05MachineFault.put("gateId", "G05");
        g05MachineFault.put("causeCategory", "MACHINE_FAULT");
        Assertions.assertEquals(
            RootCauseBucket.MACHINE_FAULT,
            analyzer.classify(DiagCategory.GATE_REJECT, "plugin.custom_health_check", g05MachineFault, "插件自定义检查失败"));

        Map<String, String> g05Whitelist = new LinkedHashMap<String, String>();
        g05Whitelist.put("gateId", "G05");
        g05Whitelist.put("causeCategory", "OUT_OF_WHITELIST");
        Assertions.assertEquals(
            RootCauseBucket.OUT_OF_WHITELIST,
            analyzer.classify(DiagCategory.GATE_REJECT, "plugin.custom_boundary_check", g05Whitelist, "插件边界检查失败"));

        // G05 without explicit causeCategory and unrecognized plugin code falls back safely to TO_BE_CONFIRMED
        Map<String, String> g05Unknown = Collections.singletonMap("gateId", "G05");
        Assertions.assertEquals(
            RootCauseBucket.TO_BE_CONFIRMED,
            analyzer.classify(DiagCategory.GATE_REJECT, "plugin.opaque_rule", g05Unknown, "未知插件规则"));

        // G06 physical reachability vs probe/window transient states
        Map<String, String> g06Details = Collections.singletonMap("gateId", "G06");
        Assertions.assertEquals(
            RootCauseBucket.PLAYER_ENVIRONMENT,
            analyzer.classify(DiagCategory.GATE_REJECT, "NAV_HIGH_ALTITUDE", g06Details, "目标悬空不可达"));
        Assertions.assertEquals(
            RootCauseBucket.TO_BE_CONFIRMED,
            analyzer.classify(DiagCategory.GATE_REJECT, "PROBE_LIMIT", g06Details, "主动探测达到限频"));
    }
}
