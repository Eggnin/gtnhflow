package com.gtnhflow.api.internal.permit;

/**
 * Result of lightweight periodic renewal for an active {@link ControlLease}.
 */
public enum LeaseRenewalStatus {
    RENEWED,
    REVOKED_SESSION_STALE,
    REVOKED_EMERGENCY_STOP,
    REVOKED_PLAYER_TAKEOVER,
    REVOKED_CONDITION_DEVIATED
}
