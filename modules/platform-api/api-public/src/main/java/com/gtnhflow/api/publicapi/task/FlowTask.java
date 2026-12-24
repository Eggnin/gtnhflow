package com.gtnhflow.api.publicapi.task;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TaskId;

/**
 * Plugin-defined generic task submitted to {@link TaskKernel}.
 *
 * <p>A task only emits immutable {@link ActionRequest} intents and read-only {@link GateCheck}
 * rules; it never holds restricted execution ports or mutates game state directly.
 */
public interface FlowTask {

    TaskId taskId();

    String pluginId();

    String title();

    Set<ResourceKey> declaredResources();

    List<GateCheck> gateChecks();

    Optional<ActionRequest> nextAction(TaskExecutionView view);

    /**
     * Only after nextAction returns empty. Keep observing passive evidence on later dispatch ticks,
     * with no action or permit. The first deadline cannot be extended by subsequent observations.
     * Empty retains the original completion semantics.
     */
    default OptionalLong passiveWaitDeadlineNanos() {
        return OptionalLong.empty();
    }
}
