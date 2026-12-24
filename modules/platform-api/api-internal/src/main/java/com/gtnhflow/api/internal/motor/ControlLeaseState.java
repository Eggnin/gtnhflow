package com.gtnhflow.api.internal.motor;

/**
 * Observed execution state of an active or terminated {@code ControlLease} reported by
 * {@code platform-motor} back to {@code platform-runtime} (specs/platform-motor.md §1).
 */
public enum ControlLeaseState {
    ACTIVE,
    COMPLETED,
    BLOCKED,
    REVOKED_PLAYER_TAKEOVER,
    REVOKED_EMERGENCY_STOP,
    EXPIRED
}
