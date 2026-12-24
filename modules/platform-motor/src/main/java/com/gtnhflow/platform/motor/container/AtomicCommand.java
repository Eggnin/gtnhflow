package com.gtnhflow.platform.motor.container;

import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;

/**
 * Only the immutable action facts needed for G06, the dispatch recheck and later receipt matching.
 * In particular, neither a permit nor its authority token survives the dispatch call.
 */
final class AtomicCommand {

    final ActionId actionId;
    final TaskId taskId;
    final TaskGeneration generation;
    final ActionKind kind;
    final TargetRef target;
    final Optional<ContainerSessionId> container;
    final Map<String, String> parameters;

    AtomicCommand(ActionRequest request) {
        actionId = request.actionId();
        taskId = request.taskId();
        generation = request.generation();
        kind = request.actionKind();
        target = request.targetRef();
        container = request.containerSessionId();
        parameters = request.parameters();
    }

    AtomicCommand(ActionPermit permit) {
        actionId = permit.actionId();
        taskId = permit.taskId();
        generation = permit.generation();
        kind = permit.actionKind();
        target = permit.targetRef();
        container = permit.containerSessionId();
        parameters = permit.boundParameters();
    }
}
