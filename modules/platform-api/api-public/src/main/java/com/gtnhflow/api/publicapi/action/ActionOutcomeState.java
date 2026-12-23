package com.gtnhflow.api.publicapi.action;

/**
 * Mandatory five-state action outcome model (specs/platform-core.md §2.2).
 */
public enum ActionOutcomeState {
    NOT_SENT,
    PENDING,
    CONFIRMED,
    REJECTED,
    UNKNOWN
}
