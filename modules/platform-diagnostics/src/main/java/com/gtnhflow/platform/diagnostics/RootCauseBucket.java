package com.gtnhflow.platform.diagnostics;

/**
 * Canonical Chinese root-cause attribution categories for post-mortem {@code summary.md}
 * reporting only (specs/platform-diagnostics.md §4). Never drives real-time control decisions.
 */
public enum RootCauseBucket {
    PLAYER_ENVIRONMENT("[玩家环境/摆法问题]"),
    MACHINE_FAULT("[机器自身故障]"),
    EXTERNAL_INTERFERENCE("[外部管道或模组干扰]"),
    OUT_OF_WHITELIST("[超出白名单边界]"),
    INTERNAL_MOD_ERROR("[模组内部逻辑异常]"),
    TO_BE_CONFIRMED("[待确认]");

    private final String label;

    RootCauseBucket(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
