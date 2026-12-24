package com.gtnhflow.api.internal.probe;

/**
 * Terminal outcome of a single-flight active telemetry probe dispatched by {@code ActiveProbePort}
 * (specs/platform-core.md §3, specs/platform-perception.md §2, A03/A05).
 */
public enum ProbeCompletionState {
    COMPLETED_FRESH,
    FAILED_REJECTED,
    FAILED_STALE_OR_MISSING,
    TIMED_OUT,
    CANCELLED_SESSION_CHANGED
}
