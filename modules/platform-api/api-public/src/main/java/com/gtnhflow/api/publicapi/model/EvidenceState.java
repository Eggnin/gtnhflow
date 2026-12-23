package com.gtnhflow.api.publicapi.model;

/**
 * Explicit epistemic status for every perception evidence field (ARCHITECTURE_RULES.md §3.3).
 */
public enum EvidenceState {
    KNOWN,
    UNKNOWN,
    STALE,
    CONFLICTING,
    NOT_APPLICABLE
}
