package com.gtnhflow.api.publicapi.action;

/**
 * Generic platform action types spanning atomic discrete actions and continuous leased controls
 * (specs/platform-core.md §2.1). Contains zero domain-specific business actions.
 */
public enum ActionKind {
    OPEN_CONTAINER,
    CONTAINER_CLICK,
    CLOSE_CONTAINER,
    RIGHT_CLICK_BLOCK,
    ATOMIC_TRANSFER,
    SELECT_HOTBAR_SLOT,
    PLACE_BLOCK,
    ACTIVE_PROBE,
    MOVE_TO_TARGET,
    LOOK_AT_TARGET,
    CONTINUOUS_INTERACT
}
