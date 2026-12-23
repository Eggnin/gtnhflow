package com.gtnhflow.api.publicapi.action;

/**
 * Separates one-shot discrete permits from short-period continuous control leases
 * (ARCHITECTURE_RULES.md §5.2).
 */
public enum ExecutionMode {
    ATOMIC_PERMIT,
    CONTINUOUS_LEASE
}
