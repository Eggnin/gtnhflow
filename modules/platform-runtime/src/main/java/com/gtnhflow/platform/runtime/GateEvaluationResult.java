package com.gtnhflow.platform.runtime;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.id.ResourceKey;

/**
 * Complete outcome of evaluating an {@link com.gtnhflow.api.publicapi.action.ActionRequest}
 * through the unified G01-G07 {@link GatePipeline}.
 */
public final class GateEvaluationResult {

    private final GateDecision decision;
    private final ResourceLockHandle lockHandle;
    private final Set<ResourceKey> canonicalResources;
    private final ActionPermit actionPermit;
    private final ControlLease controlLease;
    private final boolean passiveCrosshairMatch;

    private GateEvaluationResult(
        GateDecision decision,
        ResourceLockHandle lockHandle,
        Set<ResourceKey> canonicalResources,
        ActionPermit actionPermit,
        ControlLease controlLease,
        boolean passiveCrosshairMatch) {
        this.decision = Objects.requireNonNull(decision, "decision");
        this.lockHandle = lockHandle;
        this.canonicalResources = canonicalResources == null
            ? Collections.<ResourceKey>emptySet()
            : Collections.unmodifiableSet(new LinkedHashSet<ResourceKey>(canonicalResources));
        this.actionPermit = actionPermit;
        this.controlLease = controlLease;
        this.passiveCrosshairMatch = passiveCrosshairMatch;
    }

    public static GateEvaluationResult allowedAtomic(
        GateDecision decision,
        ResourceLockHandle lockHandle,
        Set<ResourceKey> canonicalResources,
        ActionPermit permit) {
        return new GateEvaluationResult(
            decision,
            Objects.requireNonNull(lockHandle, "lockHandle"),
            canonicalResources,
            Objects.requireNonNull(permit, "permit"),
            null,
            false);
    }

    public static GateEvaluationResult allowedLease(
        GateDecision decision,
        ResourceLockHandle lockHandle,
        Set<ResourceKey> canonicalResources,
        ControlLease lease) {
        return new GateEvaluationResult(
            decision,
            Objects.requireNonNull(lockHandle, "lockHandle"),
            canonicalResources,
            null,
            Objects.requireNonNull(lease, "lease"),
            false);
    }

    public static GateEvaluationResult rejected(GateDecision decision) {
        return new GateEvaluationResult(decision, null, null, null, null, false);
    }

    public static GateEvaluationResult deferredForRefresh(
        GateDecision decision,
        boolean passiveCrosshairMatch) {
        return new GateEvaluationResult(decision, null, null, null, null, passiveCrosshairMatch);
    }

    public GateDecision decision() {
        return decision;
    }

    public Optional<ResourceLockHandle> lockHandle() {
        return Optional.ofNullable(lockHandle);
    }

    public Set<ResourceKey> canonicalResources() {
        return canonicalResources;
    }

    public Optional<ActionPermit> actionPermit() {
        return Optional.ofNullable(actionPermit);
    }

    public Optional<ControlLease> controlLease() {
        return Optional.ofNullable(controlLease);
    }

    public boolean passiveCrosshairMatch() {
        return passiveCrosshairMatch;
    }
}
