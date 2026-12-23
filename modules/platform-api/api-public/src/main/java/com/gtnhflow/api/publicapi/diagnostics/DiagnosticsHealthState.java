package com.gtnhflow.api.publicapi.diagnostics;

/**
 * Health state of the asynchronous black-box writer (specs/platform-diagnostics.md §3).
 */
public enum DiagnosticsHealthState {
    HEALTHY,
    DEGRADED_HIGH_WATERMARK,
    WRITE_FAILED
}
