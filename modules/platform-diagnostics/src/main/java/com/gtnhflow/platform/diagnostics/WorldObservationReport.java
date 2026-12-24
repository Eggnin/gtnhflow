package com.gtnhflow.platform.diagnostics;

import java.util.BitSet;
import java.util.Map;

import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;

/** Writer-owned counters. No event payload or free text is retained or rendered. */
final class WorldObservationReport {

    // Signed short action numbers occupy at most 65536 bits, even without replies.
    private final BitSet clicks = new BitSet();
    private boolean passive;
    private boolean observationGap;
    private long opens;
    private long mappedWindows;
    private long invalidLayouts;
    private long mappedReplies;
    private long updatesBeforeReply;
    private boolean mapped;
    private long initialSyncs;
    private long partialSyncs;
    private long cursors;
    private long clickCount;
    private long expectedSlots;
    private long accepted;
    private long rejected;
    private long unmatchedAccepted;
    private long unmatchedRejected;
    private long round;
    private long window;
    private boolean seenSync;

    void endRound() {
        round = 0;
        mapped = false;
        clicks.clear();
        seenSync = false;
    }

    void observe(DiagnosticsEvent event) {
        if (event.category() == DiagCategory.PERCEPTION_EVENT && "platform-perception".equals(event.moduleName())
            && "WAILA_PASSIVE_VERIFIED".equals(event.reasonCode())) {
            passive = true;
        }
        if (event.category() != DiagCategory.CONTAINER_OP || !"platform-motor".equals(event.moduleName())) {
            return;
        }
        Map<String, String> fields = event.details();
        if (number(fields.get("priorObservationFailures")) > 0) {
            observationGap = true;
            endRound();
        }
        String packet = fields.get("packet");
        long id = number(fields.get("windowId"));
        long observed = number(fields.get("observationRound"));
        boolean sameRound = round > 0 && round == observed;
        boolean current = sameRound && window == id;
        if ("LAYOUT".equals(packet) && "WINDOW_LAYOUT_UNAVAILABLE".equals(event.reasonCode())) {
            invalidLayouts++;
            endRound();
        } else if ("S30_APPLIED".equals(packet) && "WINDOW_LAYOUT_OBSERVED".equals(event.reasonCode())) {
            endRound();
            if (observed > 0 && id > 0 && number(fields.get("slotCount")) > 36) {
                mappedWindows++;
                round = observed;
                window = id;
                mapped = true;
                seenSync = true;
            }
        } else if ("S2D".equals(packet) && "WINDOW_OPEN_OBSERVED".equals(event.reasonCode())) {
            if (observed > 0 && id > 0) {
                endRound();
                opens++;
                round = observed;
                window = id;
                long container = number(fields.get("containerSlots"));
                expectedSlots = "0".equals(fields.get("windowType")) && (container == 27 || container == 54)
                    ? container + 36 : 0;
            }
        } else if (current && "CLOSE".equals(packet) && "WINDOW_CLOSE_OBSERVED".equals(event.reasonCode())) {
            endRound();
        } else if (current && !seenSync && "S30".equals(packet) && "WINDOW_ITEMS_OBSERVED".equals(event.reasonCode())) {
            seenSync = true;
            if (completeInitialSync(fields)) {
                initialSyncs++;
            } else {
                partialSyncs++;
            }
        } else if (sameRound && id == -1 && "S2F".equals(packet) && "SLOT_UPDATE_OBSERVED".equals(event.reasonCode())
            && "true".equals(fields.get("cursor"))) {
            cursors++;
        } else if (id > 0 && observed >= 0) {
            long action = number(fields.get("actionNumber"));
            if (action < Short.MIN_VALUE || action > Short.MAX_VALUE) {
                return;
            }
            int index = (int) action & 0xffff;
            if (current && "C0E".equals(packet) && "WINDOW_CLICK_OBSERVED".equals(event.reasonCode())) {
                clickCount++;
                clicks.set(index);
            } else if ("S32".equals(packet) && "TRANSACTION_OBSERVED".equals(event.reasonCode())) {
                receipt(fields, current, index);
            }
        }
    }

    private boolean completeInitialSync(Map<String, String> fields) {
        String counts = fields.get("counts");
        if (expectedSlots == 0 || number(fields.get("slotCount")) != expectedSlots
            || !"0".equals(fields.get("unknownSlots")) || !"false".equals(fields.get("truncated"))
            || counts == null || counts.length() > expectedSlots * 11) {
            return false;
        }
        String[] values = counts.split(",", -1);
        if (values.length != expectedSlots) {
            return false;
        }
        int empty = 0;
        int zero = 0;
        for (String value : values) {
            long count = number(value);
            if (count < -1 || count > Integer.MAX_VALUE) {
                return false;
            }
            if (count == -1) {
                empty++;
            } else if (count == 0) {
                zero++;
            }
        }
        return number(fields.get("emptySlots")) == empty && number(fields.get("zeroSlots")) == zero
            && number(fields.get("occupiedSlots")) == expectedSlots - empty - zero;
    }

    private void receipt(Map<String, String> fields, boolean current, int index) {
        String match = fields.get("matched");
        String result = fields.get("accepted");
        if (!isBoolean(match) || !isBoolean(result)) {
            return;
        }
        if (current && "true".equals(match) && clicks.get(index)) {
            clicks.clear(index);
            if ("true".equals(result)) {
                accepted++;
                String before = fields.get("slotUpdateBeforeReply");
                if (mapped && isBoolean(before)) {
                    mappedReplies++;
                    if ("true".equals(before)) updatesBeforeReply++;
                }
            } else {
                rejected++;
            }
        } else if ("true".equals(result)) {
            unmatchedAccepted++;
        } else {
            unmatchedRejected++;
        }
    }

    private static boolean isBoolean(String value) {
        return "true".equals(value) || "false".equals(value);
    }

    private static long number(String value) {
        if (value == null || value.length() > 19) {
            return Long.MIN_VALUE;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            return Long.MIN_VALUE;
        }
    }

    private String overview(boolean gap, long replies) {
        String warning = gap ? "日志有缺口，部分操作可能没有记下来。" : "";
        String blockInfo = passive ? "收到了方块信息。" : "没有记录到服务器发来的方块信息。";
        if (mappedWindows > 0 || invalidLayouts > 0) {
            return warning + blockInfo + "核对了 " + mappedWindows + " 次前台窗口布局，另有 " + invalidLayouts
                + " 次无法核对。单槽更新与交易回复的顺序仅供检查，不证明物品归属。";
        }
        if (opens == 0 && clickCount == 0 && replies == 0) {
            return warning + blockInfo + "没有记录到开窗、点击或服务器交易回复。";
        }
        return warning + blockInfo + "本次共记录到 " + opens + " 次开窗、" + clickCount + " 次点击和 "
            + replies + " 次服务器交易回复。仅凭这些记录，无法确定是哪只箱子，也不能证明物品已到账。";
    }

    String render(boolean archiveGap) {
        boolean gap = archiveGap || observationGap;
        long replies = accepted + rejected + unmatchedAccepted + unmatchedRejected;
        return "# 世界会话观察检查单\n\n"
            + overview(gap, replies) + "\n\n## 详细记录\n\n"
            + "- 日志缺口：" + (gap ? "有，以下仅统计留存记录" : "未观察到") + "\n"
            + "- 被动遥测（WAILA）：" + (passive ? "已观察到" : "未观察到") + "\n"
            + "- 开窗（S2D）：" + count(opens) + "\n"
            + "- 前台完整布局（S30 应用后）：" + count(mappedWindows) + "\n"
            + "- 布局缺失或变化：" + count(invalidLayouts) + "\n"
            + "- 已映射窗口的单笔匹配接受回复：" + count(mappedReplies) + "\n"
            + "- 其中回复前收到同槽更新（S2F）：" + count(updatesBeforeReply) + "\n"
            + "- 同轮初始同步（S30）：" + count(initialSyncs) + "（仅核对普通箱布局及背包格数）\n"
            + "- 首次同步不完整或布局未核实：" + count(partialSyncs) + "\n"
            + "- 光标更新（S2F）：" + count(cursors) + "\n"
            + "- 窗口点击请求（C0E）：" + count(clickCount) + "\n"
            + "- 服务器交易回复（S32）：" + count(replies) + "\n"
            + "- 同轮匹配且接受（S32）：" + count(accepted) + "\n"
            + "- 同轮匹配且拒绝（S32）：" + count(rejected) + "\n"
            + "- 未匹配且接受（S32）：" + count(unmatchedAccepted) + "\n"
            + "- 未匹配且拒绝（S32）：" + count(unmatchedRejected) + "\n\n"
            + "各项为世界累计，不能拼成一次成功操作。S2D 不含坐标，无法确认具体箱子。"
            + "S32 仅核对同轮窗口与点击编号，匹配不代表搬运成功。不可据此放开自动化。\n";
    }

    private static String count(long value) {
        return value == 0 ? "未观察到" : value + " 次";
    }
}
