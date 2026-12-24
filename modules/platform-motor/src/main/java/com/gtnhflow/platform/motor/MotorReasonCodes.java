package com.gtnhflow.platform.motor;

/**
 * Canonical reason codes emitted by {@code platform-motor} in G06 prechecks, lease reports,
 * and factual atomic execution reports (specs/platform-core.md §3, specs/platform-motor.md).
 */
public final class MotorReasonCodes {

    // Navigation & physical reachability (G06 / M05)
    public static final String NAV_HIGH_ALTITUDE = "NAV_HIGH_ALTITUDE";
    public static final String NAV_ALL_FACES_BLOCKED = "NAV_ALL_FACES_BLOCKED";
    public static final String NAV_CHEST_LID_BLOCKED = "NAV_CHEST_LID_BLOCKED";
    public static final String NAV_PATH_BLOCKED = "NAV_PATH_BLOCKED";
    public static final String NAV_UNLOADED_CHUNK = "NAV_UNLOADED_CHUNK";
    public static final String NAV_OUT_OF_REACH = "NAV_OUT_OF_REACH";
    public static final String NAV_NO_LOS = "NAV_NO_LOS";
    public static final String NAV_OFF_PATH = "NAV_OFF_PATH";
    public static final String NAV_STUCK = "NAV_STUCK";

    // Continuous lease transitions
    public static final String LEASE_ACTIVE = "LEASE_ACTIVE";
    public static final String LEASE_COMPLETED = "LEASE_COMPLETED";
    public static final String LEASE_EXPIRED = "LEASE_EXPIRED";
    public static final String LEASE_CONDITION_DEVIATED = "LEASE_CONDITION_DEVIATED";
    public static final String PLAYER_TAKEOVER = "PLAYER_TAKEOVER";
    public static final String EMERGENCY_STOPPED = "EMERGENCY_STOPPED";
    public static final String SESSION_STALE = "SESSION_STALE";

    // Window & container identity (M01 / M03)
    public static final String WINDOW_OPEN_PENDING = "WINDOW_OPEN_PENDING";
    public static final String WINDOW_BOUND = "WINDOW_BOUND";
    public static final String WINDOW_CHANGED = "WINDOW_CHANGED";
    public static final String WINDOW_ID_REUSED = "WINDOW_ID_REUSED";
    public static final String WINDOW_UNBOUND = "WINDOW_UNBOUND";
    public static final String WINDOW_TYPE_MISMATCH = "WINDOW_TYPE_MISMATCH";
    public static final String WINDOW_TARGET_MISMATCH = "WINDOW_TARGET_MISMATCH";
    public static final String WINDOW_BASELINE_NOT_SYNCED = "WINDOW_BASELINE_NOT_SYNCED";
    public static final String WINDOW_CLOSED = "WINDOW_CLOSED";
    public static final String WINDOW_CONFLICT = "WINDOW_CONFLICT";

    // Click & cursor safety (M03 / M04)
    public static final String IN_FLIGHT_CLICK_ACTIVE = "IN_FLIGHT_CLICK_ACTIVE";
    public static final String CURSOR_OCCUPIED = "CURSOR_OCCUPIED";
    public static final String CURSOR_MISMATCH = "CURSOR_MISMATCH";
    public static final String INVENTORY_FULL = "INVENTORY_FULL";
    public static final String FORBIDDEN_DROP_ACTION = "FORBIDDEN_DROP_ACTION";
    public static final String INVALID_PARAMETERS = "INVALID_PARAMETERS";
    public static final String RESOURCE_SCOPE_INVALID = "RESOURCE_SCOPE_INVALID";

    // Protocol verification & settlement (M01 / M02 / M04 / M06)
    public static final String PENDING_CONFIRMATION = "PENDING_CONFIRMATION";
    public static final String S32_CONFIRMED = "S32_CONFIRMED";
    public static final String S32_REJECTED_AWAITING_RESYNC = "S32_REJECTED_AWAITING_RESYNC";
    public static final String S32_REJECTED_NO_EFFECT = "S32_REJECTED_NO_EFFECT";
    public static final String S32_RESYNC_CONFIRMED = "S32_RESYNC_CONFIRMED";
    public static final String S32_RESYNC_CONFLICT = "S32_RESYNC_CONFLICT";
    public static final String S32_RESYNC_TIMEOUT = "S32_RESYNC_TIMEOUT";
    public static final String CUSTOM_PROTOCOL_CONFIRMED = "CUSTOM_PROTOCOL_CONFIRMED";
    public static final String DIRECT_BLOCK_CONFIRMED = "DIRECT_BLOCK_CONFIRMED";
    public static final String AE2_NETWORK_TOTAL_INSUFFICIENT = "AE2_NETWORK_TOTAL_INSUFFICIENT";
    public static final String UNVERIFIED_PROTOCOL_PATH = "UNVERIFIED_PROTOCOL_PATH";
    public static final String ADAPTER_UNAVAILABLE = "ADAPTER_UNAVAILABLE";
    public static final String PROTOCOL_UNSUPPORTED = "PROTOCOL_UNSUPPORTED";
    public static final String SOURCE_MUTATION_CONFLICT = "SOURCE_MUTATION_CONFLICT";
    public static final String TARGET_MUTATION_CONFLICT = "TARGET_MUTATION_CONFLICT";
    public static final String RECEIPT_TIMEOUT = "RECEIPT_TIMEOUT";
    public static final String SEND_ERROR_UNKNOWN = "SEND_ERROR_UNKNOWN";

    private MotorReasonCodes() {}
}
