package com.gtnhflow.api.publicapi.action;

import java.util.Objects;

import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;

/**
 * Resource-scoped restriction raised when an action terminates in {@link ActionOutcomeState#UNKNOWN}.
 *
 * <p>Isolated strictly to the affected {@link ResourceKey} and cleared only via trusted sync
 * verification or explicit player confirmation (specs/platform-core.md §4).
 */
public final class UnresolvedRestriction {

    private final ResourceKey resourceKey;
    private final TaskId taskId;
    private final ActionId actionId;
    private final String reasonCode;
    private final String expectedSummary;
    private final String observedSummary;
    private final DimensionId dimensionId;
    private final BlockPos3 location;
    private final long createdAtMonotonicNanos;

    public UnresolvedRestriction(
        ResourceKey resourceKey,
        TaskId taskId,
        ActionId actionId,
        String reasonCode,
        String expectedSummary,
        String observedSummary,
        DimensionId dimensionId,
        BlockPos3 location,
        long createdAtMonotonicNanos) {
        this.resourceKey = Objects.requireNonNull(resourceKey, "resourceKey");
        this.taskId = Objects.requireNonNull(taskId, "taskId");
        this.actionId = Objects.requireNonNull(actionId, "actionId");
        this.reasonCode = requireNonBlank(reasonCode, "reasonCode");
        this.expectedSummary = expectedSummary == null ? "" : expectedSummary;
        this.observedSummary = observedSummary == null ? "" : observedSummary;
        this.dimensionId = Objects.requireNonNull(dimensionId, "dimensionId");
        this.location = Objects.requireNonNull(location, "location");
        this.createdAtMonotonicNanos = createdAtMonotonicNanos;
    }

    public ResourceKey resourceKey() {
        return resourceKey;
    }

    public TaskId taskId() {
        return taskId;
    }

    public ActionId actionId() {
        return actionId;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String expectedSummary() {
        return expectedSummary;
    }

    public String observedSummary() {
        return observedSummary;
    }

    public DimensionId dimensionId() {
        return dimensionId;
    }

    public BlockPos3 location() {
        return location;
    }

    public long createdAtMonotonicNanos() {
        return createdAtMonotonicNanos;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof UnresolvedRestriction)) {
            return false;
        }
        UnresolvedRestriction other = (UnresolvedRestriction) o;
        return createdAtMonotonicNanos == other.createdAtMonotonicNanos
            && resourceKey.equals(other.resourceKey)
            && taskId.equals(other.taskId)
            && actionId.equals(other.actionId)
            && reasonCode.equals(other.reasonCode)
            && expectedSummary.equals(other.expectedSummary)
            && observedSummary.equals(other.observedSummary)
            && dimensionId.equals(other.dimensionId)
            && location.equals(other.location);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            resourceKey,
            taskId,
            actionId,
            reasonCode,
            expectedSummary,
            observedSummary,
            dimensionId,
            location,
            createdAtMonotonicNanos);
    }

    @Override
    public String toString() {
        return "UnresolvedRestriction{resource=" + resourceKey
            + ", actionId=" + actionId
            + ", reason='" + reasonCode + "'"
            + ", pos=" + location
            + "}";
    }
}
