package com.gtnhflow.api.publicapi.model;

/**
 * Explicitly separates unknown slot state, verified empty slot, zero-quantity placeholder, and
 * occupied slot (specs/platform-core.md §1).
 */
public enum SlotPresence {
    UNKNOWN,
    EMPTY,
    ZERO_QUANTITY,
    OCCUPIED
}
