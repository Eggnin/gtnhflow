package com.gtnhflow.api.publicapi.perception;

/**
 * Coarse block classification used in sparse topology snapshots.
 *
 * <p>Unloaded chunks MUST be represented explicitly as {@link #UNLOADED} and never treated as air
 * (specs/platform-perception.md §3).
 */
public enum BlockTopologyState {
    AIR,
    SOLID,
    PASSABLE_NON_AIR,
    INTERACTABLE,
    UNLOADED,
    /** Outside the published bounds. The load state and block type are both unknown. */
    OUT_OF_BOUNDS
}
