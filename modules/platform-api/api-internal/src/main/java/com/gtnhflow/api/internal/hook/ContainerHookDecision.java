package com.gtnhflow.api.internal.hook;

/**
 * Immediate directive returned to a thin container window mixin. Unbound hooks default to
 * {@link #PASS_THROUGH} to preserve vanilla player GUI behavior.
 */
public enum ContainerHookDecision {
    PASS_THROUGH,
    /** Keep the matching incoming screen offscreen while the server finishes opening it. */
    HOLD_FOR_SYNC,
    SUPPRESS_GUI_OPEN
}
