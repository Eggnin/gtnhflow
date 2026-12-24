package com.gtnhflow.api.internal.motor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

/**
 * Purely factual before/after execution report submitted by {@code platform-motor} to
 * {@code platform-runtime}. Contains measured slot facts without subjective fault attribution
 * (ARCHITECTURE_RULES.md §6.3, specs/platform-motor.md §3).
 */
public final class MotorExecutionReport {

    private final ActionId actionId;
    private final ActionOutcomeState state;
    private final String reasonCode;
    private final String message;
    private final long verifiedUnits;
    private final ContainerSessionId containerSessionId;
    private final List<SlotSnapshot> beforeSlots;
    private final List<SlotSnapshot> afterSlots;
    private final Set<ResourceKey> affectedResources;
    private final boolean unrelatedMutationObserved;
    private final long completedAtMonotonicNanos;

    public MotorExecutionReport(
        ActionId actionId,
        ActionOutcomeState state,
        String reasonCode,
        String message,
        long verifiedUnits,
        ContainerSessionId containerSessionId,
        List<SlotSnapshot> beforeSlots,
        List<SlotSnapshot> afterSlots,
        Set<ResourceKey> affectedResources,
        boolean unrelatedMutationObserved,
        long completedAtMonotonicNanos) {
        this.actionId = Objects.requireNonNull(actionId, "actionId");
        this.state = Objects.requireNonNull(state, "state");
        this.reasonCode = reasonCode == null ? "" : reasonCode;
        this.message = message == null ? "" : message;
        if (verifiedUnits < 0L) {
            throw new IllegalArgumentException("verifiedUnits must be >= 0, got " + verifiedUnits);
        }
        this.verifiedUnits = verifiedUnits;
        this.containerSessionId = containerSessionId;
        this.beforeSlots = copySlots(beforeSlots, "beforeSlots element");
        this.afterSlots = copySlots(afterSlots, "afterSlots element");
        this.affectedResources = copyResources(affectedResources);
        this.unrelatedMutationObserved = unrelatedMutationObserved;
        this.completedAtMonotonicNanos = completedAtMonotonicNanos;
    }

    public ActionId actionId() {
        return actionId;
    }

    public ActionOutcomeState state() {
        return state;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String message() {
        return message;
    }

    public long verifiedUnits() {
        return verifiedUnits;
    }

    public Optional<ContainerSessionId> containerSessionId() {
        return Optional.ofNullable(containerSessionId);
    }

    public List<SlotSnapshot> beforeSlots() {
        return beforeSlots;
    }

    public List<SlotSnapshot> afterSlots() {
        return afterSlots;
    }

    /**
     * Physical resources identified by the motor. With UNKNOWN, omission alone cannot rule out
     * an effect on another resource in the permit's possible effect set.
     */
    public Set<ResourceKey> affectedResources() {
        return affectedResources;
    }

    public boolean unrelatedMutationObserved() {
        return unrelatedMutationObserved;
    }

    public long completedAtMonotonicNanos() {
        return completedAtMonotonicNanos;
    }

    private static List<SlotSnapshot> copySlots(List<SlotSnapshot> input, String elementName) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyList();
        }
        List<SlotSnapshot> copy = new ArrayList<SlotSnapshot>(input.size());
        for (SlotSnapshot slot : input) {
            copy.add(Objects.requireNonNull(slot, elementName));
        }
        return Collections.unmodifiableList(copy);
    }

    private static Set<ResourceKey> copyResources(Set<ResourceKey> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptySet();
        }
        Set<ResourceKey> copy = new LinkedHashSet<ResourceKey>(input.size());
        for (ResourceKey key : input) {
            copy.add(Objects.requireNonNull(key, "affectedResources element"));
        }
        return Collections.unmodifiableSet(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MotorExecutionReport)) {
            return false;
        }
        MotorExecutionReport other = (MotorExecutionReport) o;
        return verifiedUnits == other.verifiedUnits
            && unrelatedMutationObserved == other.unrelatedMutationObserved
            && completedAtMonotonicNanos == other.completedAtMonotonicNanos
            && actionId.equals(other.actionId)
            && state == other.state
            && reasonCode.equals(other.reasonCode)
            && message.equals(other.message)
            && Objects.equals(containerSessionId, other.containerSessionId)
            && beforeSlots.equals(other.beforeSlots)
            && afterSlots.equals(other.afterSlots)
            && affectedResources.equals(other.affectedResources);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            actionId,
            state,
            reasonCode,
            message,
            verifiedUnits,
            containerSessionId,
            beforeSlots,
            afterSlots,
            affectedResources,
            unrelatedMutationObserved,
            completedAtMonotonicNanos);
    }

    @Override
    public String toString() {
        return "MotorExecutionReport{actionId=" + actionId
            + ", state=" + state
            + ", verifiedUnits=" + verifiedUnits
            + "}";
    }
}
