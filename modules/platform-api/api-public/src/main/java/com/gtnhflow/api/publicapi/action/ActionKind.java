package com.gtnhflow.api.publicapi.action;

/**
 * Generic platform action types spanning atomic discrete actions and continuous leased controls
 * (specs/platform-core.md §2.1). Each kind binds strictly to its canonical {@link ExecutionMode}.
 * Contains zero domain-specific business actions.
 */
public enum ActionKind {
    OPEN_CONTAINER(ExecutionMode.ATOMIC_PERMIT),
    CONTAINER_CLICK(ExecutionMode.ATOMIC_PERMIT),
    CLOSE_CONTAINER(ExecutionMode.ATOMIC_PERMIT),
    RIGHT_CLICK_BLOCK(ExecutionMode.ATOMIC_PERMIT),
    ATOMIC_TRANSFER(ExecutionMode.ATOMIC_PERMIT),
    SELECT_HOTBAR_SLOT(ExecutionMode.ATOMIC_PERMIT),
    PLACE_BLOCK(ExecutionMode.ATOMIC_PERMIT),
    ACTIVE_PROBE(ExecutionMode.ATOMIC_PERMIT),
    MOVE_TO_TARGET(ExecutionMode.CONTINUOUS_LEASE),
    LOOK_AT_TARGET(ExecutionMode.CONTINUOUS_LEASE),
    CONTINUOUS_INTERACT(ExecutionMode.CONTINUOUS_LEASE);

    private final ExecutionMode requiredExecutionMode;

    ActionKind(ExecutionMode requiredExecutionMode) {
        this.requiredExecutionMode = requiredExecutionMode;
    }

    public ExecutionMode requiredExecutionMode() {
        return requiredExecutionMode;
    }
}
