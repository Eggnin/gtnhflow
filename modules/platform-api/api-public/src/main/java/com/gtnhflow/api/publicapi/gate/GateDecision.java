package com.gtnhflow.api.publicapi.gate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable decision produced by a single {@link GateCheck} or the full G01-G07 pipeline.
 */
public final class GateDecision {

    private final GateDecisionStatus status;
    private final GateId decidedAtGate;
    private final List<GateId> passedGates;
    private final GateReason reason;

    private GateDecision(GateDecisionStatus status, GateId decidedAtGate, List<GateId> passedGates, GateReason reason) {
        this.status = Objects.requireNonNull(status, "status");
        this.decidedAtGate = Objects.requireNonNull(decidedAtGate, "decidedAtGate");
        this.passedGates = copyGates(passedGates);
        if (status != GateDecisionStatus.ALLOW && reason == null) {
            throw new IllegalArgumentException("Non-ALLOW GateDecision requires a GateReason");
        }
        this.reason = reason;
    }

    public static GateDecision allow(GateId decidedAtGate, List<GateId> passedGates) {
        return new GateDecision(GateDecisionStatus.ALLOW, decidedAtGate, passedGates, null);
    }

    public static GateDecision reject(GateId decidedAtGate, List<GateId> passedGates, GateReason reason) {
        return new GateDecision(
            GateDecisionStatus.REJECT,
            decidedAtGate,
            passedGates,
            Objects.requireNonNull(reason, "reason"));
    }

    public static GateDecision deferForRefresh(GateId decidedAtGate, List<GateId> passedGates, GateReason reason) {
        return new GateDecision(
            GateDecisionStatus.DEFER_FOR_REFRESH,
            decidedAtGate,
            passedGates,
            Objects.requireNonNull(reason, "reason"));
    }

    public GateDecisionStatus status() {
        return status;
    }

    public GateId decidedAtGate() {
        return decidedAtGate;
    }

    public List<GateId> passedGates() {
        return passedGates;
    }

    public Optional<GateReason> reason() {
        return Optional.ofNullable(reason);
    }

    public boolean isAllowed() {
        return status == GateDecisionStatus.ALLOW;
    }

    private static List<GateId> copyGates(List<GateId> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyList();
        }
        List<GateId> copy = new ArrayList<GateId>(input.size());
        for (GateId gate : input) {
            copy.add(Objects.requireNonNull(gate, "passedGates element"));
        }
        return Collections.unmodifiableList(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof GateDecision)) {
            return false;
        }
        GateDecision other = (GateDecision) o;
        return status == other.status
            && decidedAtGate == other.decidedAtGate
            && passedGates.equals(other.passedGates)
            && Objects.equals(reason, other.reason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(status, decidedAtGate, passedGates, reason);
    }

    @Override
    public String toString() {
        return "GateDecision{status=" + status
            + ", gate=" + decidedAtGate
            + (reason != null ? ", reason=" + reason : "")
            + "}";
    }
}
