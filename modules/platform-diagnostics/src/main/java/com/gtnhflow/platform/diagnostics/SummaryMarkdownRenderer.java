package com.gtnhflow.platform.diagnostics;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Renders the one-page Chinese post-mortem {@code summary.md} for a task archive
 * (specs/platform-diagnostics.md §1, §4, D01). Preserves all diagnostic fields verbatim.
 */
final class SummaryMarkdownRenderer {

    private final DateTimeFormatter humanTimeFormatter;

    SummaryMarkdownRenderer(ZoneId zoneId) {
        this.humanTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(zoneId);
    }

    String renderTaskSummary(
        ArchiveMetadata metadata,
        TaskState terminalState,
        long closedAtEpochMillis,
        RootCauseAnalysis analysis,
        List<DiagnosticsEvent> keyEvents,
        Map<String, Long> authoritativeSequencesByEventId,
        List<String> snapshotSummaries,
        boolean hasGaps,
        String gapSummary) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("# GTNH Flow 任务诊断摘要\n\n");

        sb.append("## 基本信息\n");
        sb.append("- **任务编号**：`").append(metadata.entityId()).append("`\n");
        sb.append("- **所属世界会话**：`").append(metadata.parentSessionId()).append("`\n");
        sb.append("- **来源模块/插件**：`").append(metadata.pluginId()).append("`\n");
        sb.append("- **任务标题**：").append(metadata.title()).append("\n");
        sb.append("- **开始时间**：").append(formatTime(metadata.openedAtEpochMillis())).append("\n");
        sb.append("- **结束时间**：").append(formatTime(closedAtEpochMillis)).append("\n");
        sb.append("- **终态**：`").append(terminalState.name()).append("`\n");
        sb.append("- **事件总数**：").append(metadata.eventCount()).append("\n");
        sb.append("- **快照总数**：").append(snapshotSummaries.size()).append("\n");
        sb.append("- **完整性状态**：")
            .append(hasGaps ? "不完整（存在记录缺口：" + gapSummary + "）" : "完整（异步排空核验通过）")
            .append("\n\n");

        sb.append("## 首因判定（仅供复盘展示，不参与实时控制）\n");
        if (analysis.taskSucceeded()) {
            sb.append("- **结论**：任务正常完成\n");
            sb.append("- **说明**：").append(analysis.explanation()).append("\n\n");
        } else {
            sb.append("- **归因分类**：**").append(analysis.bucket().label()).append("**\n");
            if (!analysis.rootCauseCode().isEmpty()) {
                sb.append("- **首因原因码**：`").append(analysis.rootCauseCode()).append("`\n");
            }
            sb.append("- **首因说明**：").append(analysis.explanation()).append("\n");
            if (analysis.primaryEvent().isPresent()) {
                DiagnosticsEvent primary = analysis.primaryEvent().get();
                long displaySeq = resolveSeq(primary, authoritativeSequencesByEventId);
                sb.append("- **首因事件**：`").append(primary.eventId()).append("`")
                    .append("（序号 `").append(displaySeq).append("`")
                    .append("，tick `").append(primary.clientTick()).append("`")
                    .append("，模块 `").append(primary.moduleName()).append("`")
                    .append("，类别 `").append(primary.category().name()).append("`）\n");
                Map<String, String> details = primary.details();
                if (!details.isEmpty()) {
                    sb.append("- **实测与上下文**：");
                    boolean first = true;
                    for (Map.Entry<String, String> entry : details.entrySet()) {
                        if (!first) {
                            sb.append("；");
                        }
                        first = false;
                        sb.append("`").append(entry.getKey()).append("`=").append(entry.getValue());
                    }
                    sb.append("\n");
                }
            }
            sb.append("\n");
        }

        if (!analysis.secondaryEvents().isEmpty()) {
            sb.append("## 后续次生异常（已隔离，未覆盖首因）\n");
            int limit = Math.min(analysis.secondaryEvents().size(), 10);
            for (int i = 0; i < limit; i++) {
                DiagnosticsEvent sec = analysis.secondaryEvents().get(i);
                sb.append("- `").append(sec.eventId()).append("` ")
                    .append("[`").append(sec.category().name()).append("` / `").append(sec.reasonCode()).append("`] ")
                    .append(sec.message())
                    .append("（tick `").append(sec.clientTick()).append("`）\n");
            }
            sb.append("\n");
        }

        sb.append("## 关键时间线摘录\n");
        if (keyEvents == null || keyEvents.isEmpty()) {
            sb.append("- 无记录事件。\n\n");
        } else {
            int limit = Math.min(keyEvents.size(), 12);
            for (int i = 0; i < limit; i++) {
                DiagnosticsEvent ev = keyEvents.get(i);
                long displaySeq = resolveSeq(ev, authoritativeSequencesByEventId);
                sb.append("- `#").append(displaySeq).append("` ")
                    .append("tick=").append(ev.clientTick()).append(" ")
                    .append("`").append(ev.category().name()).append("` ")
                    .append(ev.reasonCode().isEmpty() ? "" : "`" + ev.reasonCode() + "` ")
                    .append(ev.message())
                    .append("\n");
            }
            sb.append("\n");
        }

        sb.append("## 现场快照索引\n");
        if (snapshotSummaries.isEmpty()) {
            sb.append("- 本次任务未触发额外现场快照。\n\n");
        } else {
            for (String item : snapshotSummaries) {
                sb.append("- ").append(item).append("\n");
            }
            sb.append("\n");
        }

        sb.append("## 本地留存说明\n");
        sb.append("- 本摘要及关联 `timeline.jsonl`、`snapshots/*.json.gz` 仅按原始坐标原样保存在本地硬盘，绝不自动上传。\n");
        sb.append("- 黑匣子不主动采集账号凭据、会话令牌或玩家聊天内容，所有已上报的诊断排障字段均原样留存。\n");
        return sb.toString();
    }

    String renderIncompleteCrashBanner(String entityId, long detectedAtEpochMillis) {
        return renderIncompleteBanner(entityId, detectedAtEpochMillis, "检测到异常强制退出或崩溃");
    }

    String renderInterruptedBanner(String entityId, long detectedAtEpochMillis) {
        return renderIncompleteBanner(entityId, detectedAtEpochMillis, "会话结束时尚未收到任务终态");
    }

    private String renderIncompleteBanner(String entityId, long detectedAtEpochMillis, String reason) {
        StringBuilder sb = new StringBuilder(384);
        sb.append("# GTNH Flow 任务诊断摘要（不完整）\n\n");
        sb.append("> **警告：").append(reason).append("，本归档未完成正常封存，已标记为【不完整】且禁止续写。**\n\n");
        sb.append("- **任务编号**：`").append(entityId).append("`\n");
        sb.append("- **检测时间**：").append(formatTime(detectedAtEpochMillis)).append("\n");
        sb.append("- **归因分类**：**").append(RootCauseBucket.TO_BE_CONFIRMED.label()).append("**\n");
        sb.append("- **说明**：已隔离此残缺归档，不会自动续跑旧任务。\n");
        return sb.toString();
    }

    private static long resolveSeq(DiagnosticsEvent event, Map<String, Long> authoritativeSequencesByEventId) {
        if (authoritativeSequencesByEventId != null) {
            Long seq = authoritativeSequencesByEventId.get(event.eventId());
            if (seq != null) {
                return seq.longValue();
            }
        }
        return event.sequenceNumber();
    }

    private String formatTime(long epochMillis) {
        return humanTimeFormatter.format(Instant.ofEpochMilli(epochMillis));
    }
}
