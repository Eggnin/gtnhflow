package com.gtnhflow.api.publicapi.diagnostics;

/**
 * Standard black-box event categories (specs/platform-diagnostics.md §2).
 */
public enum DiagCategory {
    UI_ACTION,
    GATE_REJECT,
    ACTION_TRACE,
    PERCEPTION_EVENT,
    NAV_TRACE,
    CONTAINER_OP,
    EXTERNAL_MUTATION,
    TASK_LIFECYCLE,
    DIAGNOSTICS_HEALTH,
    UNCAUGHT_ERROR
}
