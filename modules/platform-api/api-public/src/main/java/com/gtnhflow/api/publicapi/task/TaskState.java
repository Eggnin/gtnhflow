package com.gtnhflow.api.publicapi.task;

/**
 * Platform task lifecycle states (specs/platform-core.md §4).
 */
public enum TaskState {
    QUEUED(false),
    RUNNING(false),
    WAITING(false),
    PAUSED(false),
    RECONCILING(false),
    SUCCEEDED(true),
    FAILED(true),
    CANCELLED(true);

    private final boolean terminal;

    TaskState(boolean terminal) {
        this.terminal = terminal;
    }

    public boolean isTerminal() {
        return terminal;
    }
}
