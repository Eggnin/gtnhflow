package com.gtnhflow.api.publicapi.task;

import java.util.List;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TaskId;

/**
 * Public runtime kernel contract implemented exclusively by {@code platform-runtime}.
 */
public interface TaskKernel {

    TaskSnapshot submitTask(FlowTask task);

    Optional<TaskSnapshot> taskSnapshot(TaskId taskId);

    List<TaskSnapshot> activeTasks();

    void pauseTask(TaskId taskId, String reason);

    void resumeTask(TaskId taskId);

    void cancelTask(TaskId taskId, String reason);

    void triggerEmergencyStop(String reason);

    boolean isEmergencyStopped();

    /**
     * Explicitly clears the emergency-stop latch after player acknowledgement. Previously revoked
     * tasks remain stopped and MUST NOT auto-resume (ARCHITECTURE_RULES.md §6.1).
     */
    boolean resetEmergencyStop(String confirmationNote);

    List<UnresolvedRestriction> unresolvedRestrictions();

    boolean reconcileAndClearRestriction(ResourceKey resourceKey, String confirmationNote);

    GateDecision previewGates(ActionRequest request, List<GateCheck> pluginChecks);
}
