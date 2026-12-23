package com.gtnhflow.api.publicapi.perception;

import java.util.Objects;

import com.gtnhflow.api.publicapi.action.AccessCapability;

/**
 * Spatial authorization evaluation result following deny-wins / default-deny semantics
 * (specs/platform-perception.md §3).
 */
public final class SpatialAccessDecision {

    private final AccessCapability capability;
    private final boolean allowed;
    private final String reasonCode;
    private final String ruleSource;

    public SpatialAccessDecision(AccessCapability capability, boolean allowed, String reasonCode, String ruleSource) {
        this.capability = Objects.requireNonNull(capability, "capability");
        this.allowed = allowed;
        this.reasonCode = reasonCode == null ? "" : reasonCode;
        this.ruleSource = ruleSource == null ? "" : ruleSource;
    }

    public AccessCapability capability() {
        return capability;
    }

    public boolean allowed() {
        return allowed;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String ruleSource() {
        return ruleSource;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SpatialAccessDecision)) {
            return false;
        }
        SpatialAccessDecision other = (SpatialAccessDecision) o;
        return allowed == other.allowed
            && capability == other.capability
            && reasonCode.equals(other.reasonCode)
            && ruleSource.equals(other.ruleSource);
    }

    @Override
    public int hashCode() {
        return Objects.hash(capability, allowed, reasonCode, ruleSource);
    }

    @Override
    public String toString() {
        return "SpatialAccessDecision{capability=" + capability
            + ", allowed=" + allowed
            + ", reasonCode='" + reasonCode + "'"
            + "}";
    }
}
