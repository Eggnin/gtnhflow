package com.gtnhflow.api.publicapi.task;

import java.util.Optional;

import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.perception.VerifiedWindow;
import com.gtnhflow.api.publicapi.perception.WorldPerception;

/**
 * Read-only runtime context supplied to a {@link FlowTask} when requesting its next action intent.
 */
public interface TaskExecutionView {

    SessionId sessionId();

    TaskGeneration generation();

    /** Same read-only capability boundary as {@link FlowPluginContext#worldPerception()}. */
    WorldPerception perception();

    Optional<ActionOutcome> lastOutcome();

    /** A verified baseline is available only for this task, generation and active window. */
    default Optional<VerifiedWindow> verifiedWindow() {
        return Optional.empty();
    }

    long nowMonotonicNanos();
}
