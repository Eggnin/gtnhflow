package com.gtnhflow.platform.diagnostics;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;

final class WorldObservationReportTest {

    @TempDir
    Path root;
    private final SessionId world = new SessionId("private-world");
    private int sequence;

    private Path open(BlackBoxDiagnosticsSink sink, SessionId id) {
        sink.openWorldSession(id, new DimensionId(0), 1L);
        assertTrue(sink.flush(3000L));
        return Paths.get(sink.activeLogDirectoryPath().get()).resolve("observation.md");
    }

    private DiagnosticsEvent packet(String packet, String reason, String... pairs) {
        Map<String, String> fields = new HashMap<>();
        fields.put("packet", packet);
        fields.put("windowId", "5");
        fields.put("observationRound", "1");
        fields.put("actionNumber", "-3");
        fields.put("private-field", "private-data");
        for (int i = 0; i < pairs.length; i += 2) {
            fields.put(pairs[i], pairs[i + 1]);
        }
        return DiagnosticsEvent.builder("private-" + ++sequence, "platform-motor",
            DiagCategory.CONTAINER_OP, DiagSeverity.INFO).sessionId(world).reasonCode(reason)
            .message("private-message").details(fields).build();
    }

    private DiagnosticsEvent sync(int size) {
        return packet("S30", "WINDOW_ITEMS_OBSERVED", "slotCount", String.valueOf(size),
            "emptySlots", "0", "unknownSlots", "0", "zeroSlots", "1", "occupiedSlots", String.valueOf(size - 1),
            "truncated", "false", "counts", "0," + String.join(",", Collections.nCopies(size - 1, "1")));
    }

    private DiagnosticsEvent receipt(boolean matched, boolean accepted, String round) {
        return packet("S32", "TRANSACTION_OBSERVED", "matched", String.valueOf(matched),
            "accepted", String.valueOf(accepted), "observationRound", round);
    }

    private static void check(Path file, String... lines) throws Exception {
        String text = DiagnosticsTestSupport.readUtf8(file);
        assertFalse(text.contains("private-"));
        for (String line : lines) {
            assertTrue(text.contains(line), line + "\n" + text);
        }
    }

    @Test
    void mappedRoundsCountOnlyMatchedSingleRequestsAndDoNotExposeLocalLayout() {
        WorldObservationReport report = new WorldObservationReport();
        report.observe(packet("S30_APPLIED", "WINDOW_LAYOUT_OBSERVED", "slotCount", "39", "position", "private-coordinate"));
        report.observe(packet("C0E", "WINDOW_CLICK_OBSERVED"));
        report.observe(packet("S32", "TRANSACTION_OBSERVED", "accepted", "true", "matched", "true",
            "slotUpdateBeforeReply", "true"));
        report.observe(packet("S32", "TRANSACTION_OBSERVED", "accepted", "true", "matched", "true",
            "slotUpdateBeforeReply", "true"));
        report.observe(packet("C0E", "WINDOW_CLICK_OBSERVED", "actionNumber", "7"));
        report.observe(packet("LAYOUT", "WINDOW_LAYOUT_UNAVAILABLE"));
        report.observe(packet("S32", "TRANSACTION_OBSERVED", "actionNumber", "7", "accepted", "true",
            "matched", "true", "slotUpdateBeforeReply", "true"));
        String result = report.render(false);
        assertTrue(result.contains("前台完整布局（S30 应用后）：1 次"));
        assertTrue(result.contains("布局缺失或变化：1 次"));
        assertTrue(result.contains("单笔匹配接受回复：1 次"));
        assertTrue(result.contains("回复前收到同槽更新（S2F）：1 次"));
        assertFalse(result.contains("private-"));
    }

    @Test
    void switchSealsOnlyWrittenWorldEvidenceAndCloseDoesNotRevealFreeText() throws Exception {
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(DiagnosticsConfig.defaults(root))) {
            Path first = open(sink, world);
            sink.record(DiagnosticsEvent.builder("verified", "platform-perception", DiagCategory.PERCEPTION_EVENT,
                DiagSeverity.INFO).sessionId(world).reasonCode("WAILA_PASSIVE_VERIFIED").build());
            sink.record(packet("S2D", "WINDOW_OPEN_OBSERVED", "windowType", "0", "containerSlots", "27"));
            sink.record(sync(63));
            sink.record(sync(63));
            sink.record(packet("S2F", "SLOT_UPDATE_OBSERVED", "cursor", "true", "windowId", "-1"));
            sink.record(packet("C0E", "WINDOW_CLICK_OBSERVED"));
            sink.record(receipt(true, true, "1"));
            sink.record(receipt(true, true, "1"));
            sink.record(packet("C0E", "WINDOW_CLICK_OBSERVED"));
            sink.record(receipt(false, false, "1"));
            sink.record(receipt(true, false, "1"));
            assertTrue(sink.flush(3000));
            assertFalse(Files.exists(first));
            SessionId next = new SessionId("next");
            Path second = open(sink, next);
            check(first, "收到了方块信息。本次共记录到 1 次开窗、2 次点击和 4 次服务器交易回复。",
                "无法确定是哪只箱子，也不能证明物品已到账。", "被动遥测（WAILA）：已观察到",
                "开窗（S2D）：1 次", "同轮初始同步（S30）：1 次",
                "光标更新（S2F）：1 次", "同轮匹配且接受（S32）：1 次", "同轮匹配且拒绝（S32）：1 次",
                "未匹配且接受（S32）：1 次", "未匹配且拒绝（S32）：1 次", "日志缺口：未观察到",
                "S2D 不含坐标", "匹配不代表搬运成功", "不可据此放开自动化");
            sink.record(packet("S2D", "WINDOW_OPEN_OBSERVED"));
            sink.record(DiagnosticsEvent.builder("fake", "other", DiagCategory.PERCEPTION_EVENT,
                DiagSeverity.INFO).sessionId(next).reasonCode("WAILA_PASSIVE_VERIFIED").build());
            sink.closeWorldSession(next, "private-reason", 10L);
            assertTrue(sink.flush(3000));
            check(second, "没有记录到服务器发来的方块信息。没有记录到开窗、点击或服务器交易回复。",
                "被动遥测（WAILA）：未观察到", "开窗（S2D）：未观察到", "服务器交易回复（S32）：未观察到");
        }
    }

    @Test
    void shutdownKeepsFirstSyncAndNeverJoinsAcrossRoundsOrProducerLoss() throws Exception {
        Path file;
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(DiagnosticsConfig.defaults(root))) {
            file = open(sink, world);
            sink.record(packet("S2D", "WINDOW_OPEN_OBSERVED", "windowType", "0", "containerSlots", "54"));
            sink.record(sync(63));
            sink.record(sync(90));
            sink.record(packet("C0E", "WINDOW_CLICK_OBSERVED"));
            sink.record(packet("S2D", "WINDOW_OPEN_OBSERVED", "observationRound", "2"));
            sink.record(receipt(true, true, "2"));
            sink.record(packet("C0E", "WINDOW_CLICK_OBSERVED", "observationRound", "2"));
            sink.record(receipt(true, true, "1"));
            sink.record(packet("C08", "BLOCK_USE_OBSERVED", "priorObservationFailures", "1"));
            sink.record(receipt(true, true, "2"));
        }
        check(file, "日志有缺口，部分操作可能没有记下来。", "日志缺口：有",
            "首次同步不完整或布局未核实：1 次", "同轮初始同步（S30）：未观察到",
            "同轮匹配且接受（S32）：未观察到", "未匹配且接受（S32）：3 次");
    }

    @Test
    void staleOpenInvalidReplyAndClosedWindowCannotCreateMatches() throws Exception {
        Path file;
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(DiagnosticsConfig.defaults(root))) {
            file = open(sink, world);
            sink.record(packet("S2D", "WINDOW_OPEN_OBSERVED", "windowType", "0", "containerSlots", "54"));
            sink.record(packet("S2D", "WINDOW_OPEN_OBSERVED", "observationRound", "0"));
            sink.record(sync(90));
            sink.record(packet("C0E", "WINDOW_CLICK_OBSERVED"));
            sink.record(packet("S32", "TRANSACTION_OBSERVED", "accepted", "private-result", "matched", "true"));
            sink.record(packet("S32", "TRANSACTION_OBSERVED", "accepted", "true", "matched", "true", "windowId", "6"));
            sink.record(packet("CLOSE", "WINDOW_CLOSE_OBSERVED"));
            sink.record(receipt(true, true, "1"));
            sink.record(packet("S2F", "SLOT_UPDATE_OBSERVED", "cursor", "true", "windowId", "-1"));
        }
        check(file, "开窗（S2D）：1 次", "同轮初始同步（S30）：1 次", "服务器交易回复（S32）：2 次",
            "同轮匹配且接受（S32）：未观察到", "未匹配且接受（S32）：2 次", "光标更新（S2F）：未观察到");
    }

    @Test
    void droppedRecordBreaksRoundEvenAfterWriterRecovery() throws Exception {
        Path file;
        DiagnosticsConfig config = DiagnosticsConfig.builder(root).maxQueuedBytes(8192).highWatermarkBytes(4096).build();
        try (BlackBoxDiagnosticsSink sink = new BlackBoxDiagnosticsSink(config)) {
            file = open(sink, world);
            sink.record(packet("S2D", "WINDOW_OPEN_OBSERVED"));
            sink.record(packet("C0E", "WINDOW_CLICK_OBSERVED"));
            assertTrue(sink.flush(3000));
            sink.record(packet("S2D", "WINDOW_OPEN_OBSERVED", "large", new String(new char[9000])));
            assertTrue(sink.flush(3000));
            sink.record(receipt(true, true, "1"));
        }
        check(file, "日志有缺口，部分操作可能没有记下来。", "日志缺口：有", "开窗（S2D）：1 次", "窗口点击请求（C0E）：1 次",
            "同轮匹配且接受（S32）：未观察到", "未匹配且接受（S32）：1 次");
    }
}
