package com.gtnhflow.api.publicapi.action;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;

/**
 * Immutable verified outcome for a single action attempt. Supports verified partial completion
 * counts without ever guessing or inflating unverified progress (specs/platform-core.md §2.2).
 */
public final class ActionOutcome {

    private final ActionId actionId;
    private final ActionOutcomeState state;
    private final String reasonCode;
    private final String message;
    private final long verifiedUnits;
    private final Set<ResourceKey> affectedResources;
    private final long recordedAtMonotonicNanos;

    public ActionOutcome(
        ActionId actionId,
        ActionOutcomeState state,
        String reasonCode,
        String message,
        long verifiedUnits,
        Set<ResourceKey> affectedResources,
        long recordedAtMonotonicNanos) {
        this.actionId = Objects.requireNonNull(actionId, "actionId");
        this.state = Objects.requireNonNull(state, "state");
        this.reasonCode = reasonCode == null ? "" : reasonCode;
        this.message = message == null ? "" : message;
        if (verifiedUnits < 0L) {
            throw new IllegalArgumentException("verifiedUnits must be >= 0, got " + verifiedUnits);
        }
        this.verifiedUnits = verifiedUnits;
        this.affectedResources = copyResources(affectedResources);
        this.recordedAtMonotonicNanos = recordedAtMonotonicNanos;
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

    public Set<ResourceKey> affectedResources() {
        return affectedResources;
    }

    public long recordedAtMonotonicNanos() {
        return recordedAtMonotonicNanos;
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
        if (!(o instanceof ActionOutcome)) {
            return false;
        }
        ActionOutcome other = (ActionOutcome) o;
        return verifiedUnits == other.verifiedUnits
            && recordedAtMonotonicNanos == other.recordedAtMonotonicNanos
            && actionId.equals(other.actionId)
            && state == other.state
            && reasonCode.equals(other.reasonCode)
            && message.equals(other.message)
            && affectedResources.equals(other.affectedResources);
    }

    @Override
    public int hashCode() {
        return Objects.hash(actionId, state, reasonCode, message, verifiedUnits, affectedResources, recordedAtMonotonicNanos);
    }

    @Override
    public String toString() {
        return "ActionOutcome{actionId=" + actionId
            + ", state=" + state
            + ", reasonCode='" + reasonCode + "'"
            + ", verifiedUnits=" + verifiedUnits
            + "}";
    }
}
