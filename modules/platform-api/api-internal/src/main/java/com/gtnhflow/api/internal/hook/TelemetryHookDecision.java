package com.gtnhflow.api.internal.hook;

/**
 * Immediate directive returned to a thin telemetry mixin. Unbound hooks default to
 * {@link #PASS_THROUGH} to preserve vanilla player HUD behavior (ARCHITECTURE_RULES.md §2.4).
 */
public enum TelemetryHookDecision {
    PASS_THROUGH,
    SUPPRESS_HUD_UPDATE
}
