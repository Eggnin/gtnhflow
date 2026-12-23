package com.gtnhflow.api.publicapi.gate;

/**
 * Outcome status of evaluating one gate or the full pipeline.
 */
public enum GateDecisionStatus {
    ALLOW,
    REJECT,
    DEFER_FOR_REFRESH
}
