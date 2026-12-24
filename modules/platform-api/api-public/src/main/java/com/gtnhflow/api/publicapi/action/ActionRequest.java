package com.gtnhflow.api.publicapi.action;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;

/**
 * Deeply immutable action intent submitted to {@code TaskKernel} for evaluation through G01-G07.
 */
public final class ActionRequest {

    private final ActionId actionId;
    private final TaskId taskId;
    private final TaskGeneration generation;
    private final StepId stepId;
    private final String pluginId;
    private final ActionKind actionKind;
    private final ExecutionMode executionMode;
    private final TargetRef targetRef;
    private final AccessCapability requiredCapability;
    private final ContainerSessionId containerSessionId;
    private final EvidenceRequirement evidenceRequirement;
    private final Set<ResourceKey> requiredResources;
    private final Map<String, String> parameters;
    private final long deadlineMonotonicNanos;

    public ActionRequest(
        ActionId actionId,
        TaskId taskId,
        TaskGeneration generation,
        StepId stepId,
        String pluginId,
        ActionKind actionKind,
        ExecutionMode executionMode,
        TargetRef targetRef,
        AccessCapability requiredCapability,
        ContainerSessionId containerSessionId,
        EvidenceRequirement evidenceRequirement,
        Set<ResourceKey> requiredResources,
        Map<String, String> parameters,
        long deadlineMonotonicNanos) {
        this.actionId = Objects.requireNonNull(actionId, "actionId");
        this.taskId = Objects.requireNonNull(taskId, "taskId");
        this.generation = Objects.requireNonNull(generation, "generation");
        this.stepId = Objects.requireNonNull(stepId, "stepId");
        this.pluginId = requireNonBlank(pluginId, "pluginId");
        this.actionKind = Objects.requireNonNull(actionKind, "actionKind");
        this.executionMode = Objects.requireNonNull(executionMode, "executionMode");
        if (actionKind.requiredExecutionMode() != executionMode) {
            throw new IllegalArgumentException(
                "ActionKind " + actionKind + " requires " + actionKind.requiredExecutionMode()
                    + ", got " + executionMode);
        }
        this.targetRef = Objects.requireNonNull(targetRef, "targetRef");
        this.requiredCapability = Objects.requireNonNull(requiredCapability, "requiredCapability");
        this.containerSessionId = containerSessionId;
        this.evidenceRequirement = evidenceRequirement == null ? EvidenceRequirement.NONE : evidenceRequirement;
        if (actionKind == ActionKind.ACTIVE_PROBE && this.evidenceRequirement.allowAutoRefreshProbe()) {
            throw new IllegalArgumentException("ACTIVE_PROBE requests must never allow recursive auto-refresh probes");
        }
        this.requiredResources = copyResourceSet(requiredResources, targetRef.resourceKey());
        this.parameters = copyStringMap(parameters);
        this.deadlineMonotonicNanos = deadlineMonotonicNanos;
    }

    public ActionId actionId() {
        return actionId;
    }

    public TaskId taskId() {
        return taskId;
    }

    public TaskGeneration generation() {
        return generation;
    }

    public StepId stepId() {
        return stepId;
    }

    public String pluginId() {
        return pluginId;
    }

    public ActionKind actionKind() {
        return actionKind;
    }

    public ExecutionMode executionMode() {
        return executionMode;
    }

    public TargetRef targetRef() {
        return targetRef;
    }

    public AccessCapability requiredCapability() {
        return requiredCapability;
    }

    public Optional<ContainerSessionId> containerSessionId() {
        return Optional.ofNullable(containerSessionId);
    }

    public EvidenceRequirement evidenceRequirement() {
        return evidenceRequirement;
    }

    public Set<ResourceKey> requiredResources() {
        return requiredResources;
    }

    public Map<String, String> parameters() {
        return parameters;
    }

    public long deadlineMonotonicNanos() {
        return deadlineMonotonicNanos;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    private static Set<ResourceKey> copyResourceSet(Set<ResourceKey> input, ResourceKey targetKey) {
        Set<ResourceKey> copy = new LinkedHashSet<ResourceKey>();
        copy.add(targetKey);
        if (input != null) {
            for (ResourceKey key : input) {
                copy.add(Objects.requireNonNull(key, "requiredResources element"));
            }
        }
        return Collections.unmodifiableSet(copy);
    }

    private static Map<String, String> copyStringMap(Map<String, String> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> copy = new LinkedHashMap<String, String>(input.size());
        for (Map.Entry<String, String> entry : input.entrySet()) {
            String k = Objects.requireNonNull(entry.getKey(), "parameter key");
            String v = Objects.requireNonNull(entry.getValue(), "parameter value");
            copy.put(k, v);
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ActionRequest)) {
            return false;
        }
        ActionRequest other = (ActionRequest) o;
        return deadlineMonotonicNanos == other.deadlineMonotonicNanos
            && actionId.equals(other.actionId)
            && taskId.equals(other.taskId)
            && generation.equals(other.generation)
            && stepId.equals(other.stepId)
            && pluginId.equals(other.pluginId)
            && actionKind == other.actionKind
            && executionMode == other.executionMode
            && targetRef.equals(other.targetRef)
            && requiredCapability == other.requiredCapability
            && Objects.equals(containerSessionId, other.containerSessionId)
            && evidenceRequirement.equals(other.evidenceRequirement)
            && requiredResources.equals(other.requiredResources)
            && parameters.equals(other.parameters);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            actionId,
            taskId,
            generation,
            stepId,
            pluginId,
            actionKind,
            executionMode,
            targetRef,
            requiredCapability,
            containerSessionId,
            evidenceRequirement,
            requiredResources,
            parameters,
            deadlineMonotonicNanos);
    }

    @Override
    public String toString() {
        return "ActionRequest{actionId=" + actionId
            + ", kind=" + actionKind
            + ", mode=" + executionMode
            + ", target=" + targetRef.position()
            + "}";
    }
}
