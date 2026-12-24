package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.internal.motor.MotorPrecheckResult;
import com.gtnhflow.api.internal.motor.MotorService;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.probe.ActiveProbePort;
import com.gtnhflow.api.internal.probe.ProbeQuotaDecision;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.action.ExecutionMode;
import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateCheckContext;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateDecisionStatus;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.gate.GateReason;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.EvidenceState;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.SpatialAccessDecision;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;

/**
 * Sole explicit unified gate pipeline (G01-G07) owned by {@code platform-runtime}
 * (ARCHITECTURE_RULES.md §5, specs/platform-core.md §3, A01-A05).
 *
 * <p>Executes stages in strict order G01 -> G07, short-circuits on the first rejection, emits
 * exactly one primary {@link DiagCategory#GATE_REJECT} event per rejection, and releases any
 * newly acquired group lock or unused diagnostics reservation on every rejection or G04 deferral.
 */
public final class GatePipeline {

    /**
     * Read-only runtime state queried by G01, G02, G04, and G07 during live evaluation.
     */
    public interface RuntimeGateContext {

        boolean isEmergencyStopped();

        boolean isPlayerTakeoverActive();

        Optional<SessionId> activeSessionId();

        Optional<DimensionId> activeDimensionId();

        Optional<WorldKey> activeWorldKey();

        boolean isPluginRegistered(String pluginId);

        boolean isTaskGenerationActiveForGate(TaskId taskId, TaskGeneration generation, boolean isDerivedProbe);

        boolean canAutoRefreshStep(TaskId taskId, TaskGeneration generation, StepId stepId);
    }

    private final RuntimeClock clock;
    private final RuntimeIdGenerator idGenerator;
    private final RuntimeConfig config;
    private final WorldPerception perception;
    private final MotorService motorService;
    private final ActiveProbePort activeProbePort;
    private final DiagnosticsSink diagnosticsSink;
    private final ResourceLockManager lockManager;
    private final UnresolvedRestrictionRegistry restrictionRegistry;
    private final ActionSupportPolicy actionSupportPolicy;
    private final RuntimePermitIssuer permitIssuer;

    public GatePipeline(
        RuntimeClock clock,
        RuntimeIdGenerator idGenerator,
        RuntimeConfig config,
        WorldPerception perception,
        MotorService motorService,
        ActiveProbePort activeProbePort,
        DiagnosticsSink diagnosticsSink,
        ResourceLockManager lockManager,
        UnresolvedRestrictionRegistry restrictionRegistry,
        ActionSupportPolicy actionSupportPolicy,
        RuntimePermitIssuer permitIssuer) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.config = Objects.requireNonNull(config, "config");
        this.perception = Objects.requireNonNull(perception, "perception");
        this.motorService = Objects.requireNonNull(motorService, "motorService");
        this.activeProbePort = Objects.requireNonNull(activeProbePort, "activeProbePort");
        this.diagnosticsSink = Objects.requireNonNull(diagnosticsSink, "diagnosticsSink");
        this.lockManager = Objects.requireNonNull(lockManager, "lockManager");
        this.restrictionRegistry = Objects.requireNonNull(restrictionRegistry, "restrictionRegistry");
        this.actionSupportPolicy = Objects.requireNonNull(actionSupportPolicy, "actionSupportPolicy");
        this.permitIssuer = Objects.requireNonNull(permitIssuer, "permitIssuer");
    }

    /**
     * Pure read-only preview reusing G04 and G05 checks without acquiring locks, reserving
     * diagnostics budget, triggering probes, or issuing permits (specs/platform-core.md §3).
     */
    public GateDecision preview(
        ActionRequest request,
        List<GateCheck> pluginChecks,
        RuntimeGateContext runtimeContext) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(runtimeContext, "runtimeContext");

        long now = clock.monotonicNanos();
        List<GateId> passed = new ArrayList<GateId>(2);

        G04Outcome g04 = evaluateG04(request, runtimeContext, now, true);
        if (g04.status == GateDecisionStatus.REJECT) {
            return GateDecision.reject(GateId.G04, passed, g04.reason);
        }
        if (g04.status == GateDecisionStatus.DEFER_FOR_REFRESH) {
            return GateDecision.deferForRefresh(GateId.G04, passed, g04.reason);
        }
        passed.add(GateId.G04);

        GateReason g05Reject = evaluateG05(request, pluginChecks, now, true);
        if (g05Reject != null) {
            return GateDecision.reject(GateId.G05, passed, g05Reject);
        }
        passed.add(GateId.G05);

        return GateDecision.allow(GateId.G05, passed);
    }

    /**
     * Evaluates a live action request across all 7 explicit gates G01-G07.
     */
    public GateEvaluationResult evaluateLive(
        ActionRequest request,
        List<GateCheck> pluginChecks,
        RuntimeGateContext runtimeContext) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(runtimeContext, "runtimeContext");

        long now = clock.monotonicNanos();
        List<GateId> passed = new ArrayList<GateId>(7);
        boolean diagnosticsReserved = false;
        ResourceLockHandle acquiredLock = null;

        try {
            // === G01: Session, dimension, generation, deadline, emergency stop & player takeover ===
            GateReason g01Reject = evaluateG01(request, runtimeContext, now);
            if (g01Reject != null) {
                return rejectAndCleanup(request, passed, g01Reject, null, false);
            }
            passed.add(GateId.G01);

            // === G02: Diagnostics health/budget, registration, whitelist, spatial authorization ===
            G02Outcome g02 = evaluateG02(request, runtimeContext);
            diagnosticsReserved = g02.budgetReserved;
            if (g02.rejectReason != null) {
                return rejectAndCleanup(request, passed, g02.rejectReason, null, diagnosticsReserved);
            }
            passed.add(GateId.G02);

            // === G03: Resource alias canonicalization, unresolved restrictions, atomic group lock ===
            Set<ResourceKey> canonicalResources = lockManager.canonicalizeGroup(
                request.targetRef(),
                request.requiredResources(),
                perception);
            WorldKey worldKey = runtimeContext.activeWorldKey().orElse(null);

            Optional<UnresolvedRestriction> activeRestriction =
                restrictionRegistry.findAnyRestriction(worldKey, canonicalResources);
            if (activeRestriction.isPresent()) {
                UnresolvedRestriction restriction = activeRestriction.get();
                Map<String, String> measured = new LinkedHashMap<String, String>();
                measured.put("resourceKey", restriction.resourceKey().toString());
                measured.put("restrictionReason", restriction.reasonCode());
                measured.put("restrictionActionId", restriction.actionId().value());
                GateReason reason = new GateReason(
                    GateId.G03,
                    "UNRESOLVED_EFFECT",
                    "Resource is blocked by an unresolved restriction and requires reconciliation",
                    measured);
                return rejectAndCleanup(request, passed, reason, null, diagnosticsReserved);
            }

            ResourceLockManager.LockAcquireResult lockResult =
                lockManager.tryAcquireGroup(request.taskId(), request.generation(), canonicalResources);
            if (!lockResult.isAcquired()) {
                Map<String, String> measured = new LinkedHashMap<String, String>();
                if (lockResult.conflictingResource().isPresent()) {
                    measured.put("conflictingResource", lockResult.conflictingResource().get().toString());
                }
                if (lockResult.conflictingHolder().isPresent()) {
                    measured.put("holderTaskId", lockResult.conflictingHolder().get().taskId().value());
                    measured.put("holderTokenId", String.valueOf(lockResult.conflictingHolder().get().tokenId()));
                }
                GateReason reason = new GateReason(
                    GateId.G03,
                    "RESOURCE_BUSY",
                    "Target resource group is locked by another active holder",
                    measured);
                return rejectAndCleanup(request, passed, reason, null, diagnosticsReserved);
            }
            acquiredLock = lockResult.handle().get();
            passed.add(GateId.G03);

            // === G04: World evidence validity, freshness, applicability & bounded refresh check ===
            G04Outcome g04 = evaluateG04(request, runtimeContext, now, false);
            if (g04.status == GateDecisionStatus.REJECT) {
                return rejectAndCleanup(request, passed, g04.reason, acquiredLock, diagnosticsReserved);
            }
            if (g04.status == GateDecisionStatus.DEFER_FOR_REFRESH) {
                // Release group lock and unused diagnostics reservation BEFORE waiting/probing (A03).
                lockManager.release(acquiredLock);
                releaseDiagnosticsReservation(request, diagnosticsReserved);
                GateDecision deferred = GateDecision.deferForRefresh(GateId.G04, passed, g04.reason);
                return GateEvaluationResult.deferredForRefresh(deferred, g04.passiveCrosshairMatch);
            }
            passed.add(GateId.G04);

            // === G05: Plugin read-only rules (strictly tightening, no duplicates, exception-safe) ===
            GateReason g05Reject = evaluateG05(request, pluginChecks, now, false);
            if (g05Reject != null) {
                return rejectAndCleanup(request, passed, g05Reject, acquiredLock, diagnosticsReserved);
            }
            passed.add(GateId.G05);

            // === G06: Motor physical feasibility or ActiveProbe quota ===
            GateReason g06Reject = evaluateG06(request, now);
            if (g06Reject != null) {
                return rejectAndCleanup(request, passed, g06Reject, acquiredLock, diagnosticsReserved);
            }
            passed.add(GateId.G06);

            // === G07: Main-thread volatile precondition re-check & permit/lease issuance ===
            long g07Now = clock.monotonicNanos();
            GateReason g07Reject = evaluateG07Preconditions(
                request,
                runtimeContext,
                worldKey,
                canonicalResources,
                acquiredLock,
                g07Now);
            if (g07Reject != null) {
                return rejectAndCleanup(request, passed, g07Reject, acquiredLock, diagnosticsReserved);
            }

            if (request.executionMode() == ExecutionMode.ATOMIC_PERMIT) {
                ActionPermit permit = permitIssuer.issueAtomicPermit(request, g07Now);
                passed.add(GateId.G07);
                GateDecision allowed = GateDecision.allow(GateId.G07, passed);
                return GateEvaluationResult.allowedAtomic(allowed, acquiredLock, canonicalResources, permit);
            }

            int leaseTicks = resolveLeaseDurationTicks(request);
            ControlLease lease = permitIssuer.issueControlLease(
                request,
                leaseTicks,
                request.parameters(),
                g07Now);
            passed.add(GateId.G07);
            GateDecision allowed = GateDecision.allow(GateId.G07, passed);
            return GateEvaluationResult.allowedLease(allowed, acquiredLock, canonicalResources, lease);
        } catch (RuntimeException ex) {
            recordUncaughtError(request, "GATE_PIPELINE_EXCEPTION", ex);
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("exceptionType", ex.getClass().getName());
            measured.put("exceptionMessage", ex.getMessage() == null ? "" : ex.getMessage());
            GateId failedGate = passed.isEmpty() ? GateId.G01 : nextGateAfter(passed.get(passed.size() - 1));
            GateReason reason = new GateReason(
                failedGate,
                "GATE_INTERNAL_ERROR",
                "Unexpected exception during gate evaluation",
                measured);
            return rejectAndCleanup(request, passed, reason, acquiredLock, diagnosticsReserved);
        }
    }

    /**
     * Evaluates whether a newly arrived telemetry snapshot satisfies all required fields in
     * {@code requirement}. Used both by G04 and by probe-completion wakeup validation (A05).
     */
    TelemetryCheckResult checkTelemetrySatisfaction(
        TargetTelemetrySnapshot telemetry,
        EvidenceRequirement requirement,
        SessionId activeSessionId,
        DimensionId activeDimensionId,
        long nowMonotonicNanos) {
        if (requirement.requiredTelemetryFields().isEmpty()) {
            return TelemetryCheckResult.satisfied();
        }
        if (telemetry == null) {
            return TelemetryCheckResult.missing(
                "EVIDENCE_UNKNOWN",
                new ArrayList<String>(requirement.requiredTelemetryFields()),
                Collections.<String>emptyList(),
                false,
                "No telemetry snapshot available for target");
        }
        if (activeSessionId != null && !telemetry.stamp().sessionId().equals(activeSessionId)) {
            return TelemetryCheckResult.missing(
                "EVIDENCE_STALE",
                Collections.<String>emptyList(),
                new ArrayList<String>(requirement.requiredTelemetryFields()),
                false,
                "Telemetry snapshot belongs to a stale session");
        }
        if (activeDimensionId != null && !telemetry.stamp().dimensionId().equals(activeDimensionId)) {
            return TelemetryCheckResult.missing(
                "EVIDENCE_STALE",
                Collections.<String>emptyList(),
                new ArrayList<String>(requirement.requiredTelemetryFields()),
                false,
                "Telemetry snapshot belongs to a different dimension");
        }
        if (requirement.maxFreshnessMs() > 0L
            && telemetry.stamp().freshnessMs(nowMonotonicNanos) > requirement.maxFreshnessMs()) {
            return TelemetryCheckResult.missing(
                "EVIDENCE_STALE",
                Collections.<String>emptyList(),
                new ArrayList<String>(requirement.requiredTelemetryFields()),
                false,
                "Telemetry snapshot exceeded maxFreshnessMs ("
                    + telemetry.stamp().freshnessMs(nowMonotonicNanos) + " > "
                    + requirement.maxFreshnessMs() + ")");
        }

        List<String> unknownFields = new ArrayList<String>();
        List<String> staleFields = new ArrayList<String>();
        List<String> conflictingFields = new ArrayList<String>();

        for (String fieldName : requirement.requiredTelemetryFields()) {
            EvidenceValue<?> value = extractTelemetryField(telemetry, fieldName);
            if (value == null) {
                unknownFields.add(fieldName);
                continue;
            }
            EvidenceState state = value.state();
            if (state == EvidenceState.KNOWN || state == EvidenceState.NOT_APPLICABLE) {
                continue;
            }
            if (state == EvidenceState.CONFLICTING) {
                conflictingFields.add(fieldName);
            } else if (state == EvidenceState.STALE) {
                staleFields.add(fieldName);
            } else {
                unknownFields.add(fieldName);
            }
        }

        if (!conflictingFields.isEmpty()) {
            return TelemetryCheckResult.missing(
                "EVIDENCE_CONFLICTING",
                conflictingFields,
                staleFields,
                true,
                "Conflicting evidence for required fields: " + joinCsv(conflictingFields));
        }
        if (!staleFields.isEmpty()) {
            return TelemetryCheckResult.missing(
                "EVIDENCE_STALE",
                unknownFields,
                staleFields,
                false,
                "Stale telemetry fields: " + joinCsv(staleFields));
        }
        if (!unknownFields.isEmpty()) {
            return TelemetryCheckResult.missing(
                "EVIDENCE_UNKNOWN",
                unknownFields,
                staleFields,
                false,
                "Missing/unknown required telemetry fields: " + joinCsv(unknownFields));
        }
        return TelemetryCheckResult.satisfied();
    }

    private GateReason evaluateG01(ActionRequest request, RuntimeGateContext runtimeContext, long nowMonotonicNanos) {
        if (runtimeContext.isEmergencyStopped()) {
            return new GateReason(
                GateId.G01,
                "EMERGENCY_STOPPED",
                "Emergency stop is active; all new actions are rejected",
                singletonMap("emergencyStopped", "true"));
        }
        if (runtimeContext.isPlayerTakeoverActive()) {
            return new GateReason(
                GateId.G01,
                "PLAYER_TAKEOVER",
                "Player manual takeover is active; automated actions are blocked",
                singletonMap("playerTakeover", "true"));
        }
        Optional<SessionId> activeSession = runtimeContext.activeSessionId();
        if (!activeSession.isPresent() || !activeSession.get().equals(request.targetRef().sessionId())) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("requestSessionId", request.targetRef().sessionId().value());
            measured.put("activeSessionId", activeSession.isPresent() ? activeSession.get().value() : "NONE");
            return new GateReason(
                GateId.G01,
                "SESSION_STALE",
                "Request session does not match active runtime session",
                measured);
        }
        Optional<DimensionId> activeDim = runtimeContext.activeDimensionId();
        if (!activeDim.isPresent() || !activeDim.get().equals(request.targetRef().dimensionId())) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("requestDimension", request.targetRef().dimensionId().toString());
            measured.put("activeDimension", activeDim.isPresent() ? activeDim.get().toString() : "NONE");
            return new GateReason(
                GateId.G01,
                "SESSION_STALE",
                "Request dimension does not match active player dimension",
                measured);
        }
        boolean isDerivedProbe = request.actionKind() == ActionKind.ACTIVE_PROBE;
        if (!runtimeContext.isTaskGenerationActiveForGate(request.taskId(), request.generation(), isDerivedProbe)) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("taskId", request.taskId().value());
            measured.put("generation", String.valueOf(request.generation().value()));
            return new GateReason(
                GateId.G01,
                "TASK_REVOKED",
                "Task is not active or generation has been revoked",
                measured);
        }
        if (request.deadlineMonotonicNanos() > 0L && nowMonotonicNanos > request.deadlineMonotonicNanos()) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("deadlineMonotonicNanos", String.valueOf(request.deadlineMonotonicNanos()));
            measured.put("nowMonotonicNanos", String.valueOf(nowMonotonicNanos));
            return new GateReason(
                GateId.G01,
                "DEADLINE_EXCEEDED",
                "Action request deadline has already expired",
                measured);
        }
        return null;
    }

    private G02Outcome evaluateG02(ActionRequest request, RuntimeGateContext runtimeContext) {
        DiagnosticsHealthSnapshot health = diagnosticsSink.health();
        if (health == null || !health.canAcceptNewActions()) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            if (health != null) {
                measured.put("healthState", health.state().name());
                measured.put("queuedEvents", String.valueOf(health.queuedEvents()));
                measured.put("queueCapacity", String.valueOf(health.queueCapacity()));
                measured.put("gappedEventsCount", String.valueOf(health.gappedEventsCount()));
            }
            return new G02Outcome(
                false,
                new GateReason(
                    GateId.G02,
                    "DIAGNOSTICS_DEGRADED",
                    "Diagnostics writer is degraded or failed; new actions are halted",
                    measured));
        }

        boolean reserved = diagnosticsSink.reserveBudget(request.actionId(), config.estimatedEventsPerAction());
        if (!reserved) {
            return new G02Outcome(
                false,
                new GateReason(
                    GateId.G02,
                    "DIAGNOSTICS_DEGRADED",
                    "Diagnostics queue budget reservation denied",
                    singletonMap("reservation", "DENIED")));
        }

        if (!runtimeContext.isPluginRegistered(request.pluginId())) {
            return new G02Outcome(
                true,
                new GateReason(
                    GateId.G02,
                    "PLUGIN_UNREGISTERED",
                    "Owning plugin is not registered or has been disabled",
                    singletonMap("pluginId", request.pluginId())));
        }

        if (!actionSupportPolicy.isActionSupported(request.actionKind())) {
            return new G02Outcome(
                true,
                new GateReason(
                    GateId.G02,
                    "ACTION_UNSUPPORTED",
                    "ActionKind is not registered or enabled on this runtime",
                    singletonMap("actionKind", request.actionKind().name())));
        }

        Optional<String> verifiableReject = actionSupportPolicy.checkVerifiableActionContract(request);
        if (verifiableReject.isPresent()) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("actionKind", request.actionKind().name());
            measured.put("violation", verifiableReject.get());
            return new G02Outcome(
                true,
                new GateReason(
                    GateId.G02,
                    verifiableReject.get(),
                    "Action violates single-operation verifiable execution contract",
                    measured));
        }

        Optional<String> whitelistReject = actionSupportPolicy.checkPluginWhitelist(request);
        if (whitelistReject.isPresent()) {
            return new G02Outcome(
                true,
                new GateReason(
                    GateId.G02,
                    whitelistReject.get(),
                    "Action rejected by plugin whitelist policy",
                    singletonMap("pluginId", request.pluginId())));
        }

        SpatialAccessDecision access = perception.evaluateSpatialAccess(
            request.targetRef(),
            request.requiredCapability());
        if (access == null || !access.allowed()) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("capability", request.requiredCapability().name());
            measured.put("targetPos", request.targetRef().position().toString());
            if (access != null) {
                measured.put("perceptionReason", access.reasonCode());
                measured.put("ruleSource", access.ruleSource());
            }
            return new G02Outcome(
                true,
                new GateReason(
                    GateId.G02,
                    "ACCESS_DENIED",
                    "Spatial authorization denied for target and capability",
                    measured));
        }

        return new G02Outcome(true, null);
    }

    private G04Outcome evaluateG04(
        ActionRequest request,
        RuntimeGateContext runtimeContext,
        long nowMonotonicNanos,
        boolean previewOnly) {
        TargetRef targetRef = request.targetRef();
        SessionId activeSession = runtimeContext.activeSessionId().orElse(targetRef.sessionId());
        DimensionId activeDimension = runtimeContext.activeDimensionId().orElse(targetRef.dimensionId());

        Optional<TargetTelemetrySnapshot> telemetryOpt = perception.latestTelemetry(targetRef);
        TargetTelemetrySnapshot telemetry = telemetryOpt.orElse(null);

        if (telemetry != null
            && telemetry.stamp().sessionId().equals(activeSession)
            && telemetry.stamp().dimensionId().equals(activeDimension)) {
            if (telemetry.chunkLoaded().isKnown()
                && Boolean.FALSE.equals(telemetry.chunkLoaded().value().orElse(null))) {
                return G04Outcome.reject(new GateReason(
                    GateId.G04,
                    "CHUNK_UNLOADED",
                    "Target chunk is not loaded",
                    singletonMap("targetPos", targetRef.position().toString())));
            }
            if (telemetry.targetPresent().isKnown()
                && Boolean.FALSE.equals(telemetry.targetPresent().value().orElse(null))) {
                return G04Outcome.reject(new GateReason(
                    GateId.G04,
                    "TARGET_CHANGED",
                    "Target block/entity is no longer present",
                    singletonMap("targetPos", targetRef.position().toString())));
            }
        }

        Optional<TargetRef> resolvedOpt = perception.resolveTarget(
            targetRef.dimensionId(),
            targetRef.position(),
            targetRef.endpointId().orElse(null));
        if (!resolvedOpt.isPresent()) {
            Optional<SparseTopologySnapshot> topology =
                perception.latestTopology(targetRef.dimensionId(), targetRef.position(), 0);
            if (topology.isPresent() && topology.get().stateAt(targetRef.position()) == BlockTopologyState.UNLOADED) {
                return G04Outcome.reject(new GateReason(
                    GateId.G04,
                    "CHUNK_UNLOADED",
                    "Target coordinate resides in an unloaded chunk",
                    singletonMap("targetPos", targetRef.position().toString())));
            }
            return G04Outcome.reject(new GateReason(
                GateId.G04,
                "TARGET_CHANGED",
                "Target could not be resolved at expected coordinate",
                singletonMap("targetPos", targetRef.position().toString())));
        }

        TargetRef resolved = resolvedOpt.get();
        if (resolved.instanceVersion() != targetRef.instanceVersion()) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("expectedInstanceVersion", String.valueOf(targetRef.instanceVersion()));
            measured.put("actualInstanceVersion", String.valueOf(resolved.instanceVersion()));
            return G04Outcome.reject(new GateReason(
                GateId.G04,
                "TARGET_CHANGED",
                "Target instance version changed since request creation",
                measured));
        }

        // Derived ACTIVE_PROBE actions do not require pre-existing telemetry fields (specs/platform-core.md §3).
        if (request.actionKind() == ActionKind.ACTIVE_PROBE) {
            return G04Outcome.allow();
        }

        EvidenceRequirement requirement = request.evidenceRequirement();

        // Inventory trust check (only when explicitly required by this action, e.g. CONTAINER_CLICK).
        if (requirement.minimumInventoryTrustSource().isPresent()) {
            TelemetrySource minTrust = requirement.minimumInventoryTrustSource().get();
            Optional<ContainerInventorySnapshot> invOpt = perception.latestInventory(targetRef, minTrust);
            if (!invOpt.isPresent()) {
                return G04Outcome.reject(new GateReason(
                    GateId.G04,
                    "EVIDENCE_UNKNOWN",
                    "Required inventory evidence meeting trust tier is unavailable",
                    singletonMap("minimumInventoryTrustSource", minTrust.name())));
            }
            ContainerInventorySnapshot inv = invOpt.get();
            if (!inv.stamp().sessionId().equals(activeSession)
                || !inv.stamp().dimensionId().equals(activeDimension)
                || (requirement.maxFreshnessMs() > 0L
                    && inv.stamp().freshnessMs(nowMonotonicNanos) > requirement.maxFreshnessMs())) {
                Map<String, String> measured = new LinkedHashMap<String, String>();
                measured.put("inventorySource", inv.stamp().telemetrySource().name());
                measured.put("freshnessMs", String.valueOf(inv.stamp().freshnessMs(nowMonotonicNanos)));
                measured.put("maxFreshnessMs", String.valueOf(requirement.maxFreshnessMs()));
                return G04Outcome.reject(new GateReason(
                    GateId.G04,
                    "EVIDENCE_STALE",
                    "Required container inventory evidence is stale",
                    measured));
            }
            if (minTrust == TelemetrySource.CONTAINER_SYNC && !inv.slotOrderTrusted()) {
                return G04Outcome.reject(new GateReason(
                    GateId.G04,
                    "EVIDENCE_UNTRUSTED_SLOTS",
                    "Inventory snapshot does not provide trusted open-window slot ordering",
                    singletonMap("inventorySource", inv.stamp().telemetrySource().name())));
            }
        }

        TelemetryCheckResult telemetryCheck = checkTelemetrySatisfaction(
            telemetry,
            requirement,
            activeSession,
            activeDimension,
            nowMonotonicNanos);
        if (telemetryCheck.satisfied) {
            return G04Outcome.allow();
        }

        Map<String, String> measured = new LinkedHashMap<String, String>();
        if (!telemetryCheck.unknownFields.isEmpty()) {
            measured.put("missingFields", joinCsv(telemetryCheck.unknownFields));
        }
        if (!telemetryCheck.staleFields.isEmpty()) {
            measured.put("staleFields", joinCsv(telemetryCheck.staleFields));
        }
        if (telemetry != null) {
            measured.put("telemetrySource", telemetry.stamp().telemetrySource().name());
            measured.put("freshnessMs", String.valueOf(telemetry.stamp().freshnessMs(nowMonotonicNanos)));
        }

        if (telemetryCheck.conflicting) {
            return G04Outcome.reject(new GateReason(
                GateId.G04,
                telemetryCheck.reasonCode,
                telemetryCheck.message,
                measured));
        }

        if (!requirement.allowAutoRefreshProbe()) {
            measured.put("refreshBlockedReason", "AUTO_REFRESH_DISABLED");
            return G04Outcome.reject(new GateReason(
                GateId.G04,
                telemetryCheck.reasonCode,
                telemetryCheck.message,
                measured));
        }

        if (previewOnly) {
            return G04Outcome.defer(
                new GateReason(GateId.G04, telemetryCheck.reasonCode, telemetryCheck.message, measured),
                false);
        }

        if (!runtimeContext.canAutoRefreshStep(request.taskId(), request.generation(), request.stepId())) {
            measured.put("refreshBlockedReason", "REFRESH_LIMIT_REACHED");
            return G04Outcome.reject(new GateReason(
                GateId.G04,
                telemetryCheck.reasonCode,
                "Required telemetry still missing after bounded single refresh attempt",
                measured));
        }

        SpatialAccessDecision viewAccess = perception.evaluateSpatialAccess(targetRef, AccessCapability.VIEW);
        if (viewAccess == null || !viewAccess.allowed()) {
            measured.put("refreshBlockedReason", "VIEW_ACCESS_DENIED");
            return G04Outcome.reject(new GateReason(
                GateId.G04,
                telemetryCheck.reasonCode,
                "Cannot refresh missing telemetry without VIEW access",
                measured));
        }

        ProbeQuotaDecision quota = activeProbePort.evaluateProbeQuota(targetRef, nowMonotonicNanos);
        if (quota == null || !quota.adapterAvailable()) {
            measured.put("refreshBlockedReason", "NO_ADAPTER");
            return G04Outcome.reject(new GateReason(
                GateId.G04,
                telemetryCheck.reasonCode,
                "No telemetry probe adapter available to refresh missing fields",
                measured));
        }

        measured.put("passiveCrosshairMatch", String.valueOf(quota.passiveCrosshairMatch()));
        return G04Outcome.defer(
            new GateReason(GateId.G04, telemetryCheck.reasonCode, telemetryCheck.message, measured),
            quota.passiveCrosshairMatch());
    }

    private GateReason evaluateG05(
        ActionRequest request,
        List<GateCheck> pluginChecks,
        long nowMonotonicNanos,
        boolean previewOnly) {
        if (request.actionKind() == ActionKind.ACTIVE_PROBE) {
            return null;
        }
        if (pluginChecks == null || pluginChecks.isEmpty()) {
            return null;
        }

        Set<String> seenRuleKeys = new LinkedHashSet<String>();
        GateCheckContext context = new DefaultGateCheckContext(request, perception, previewOnly, nowMonotonicNanos);

        for (GateCheck check : pluginChecks) {
            if (check == null) {
                return new GateReason(
                    GateId.G05,
                    "GATE_RULE_NULL",
                    "Null GateCheck registered for stage G05",
                    Collections.<String, String>emptyMap());
            }
            String ruleKey = check.pluginId() + "." + check.ruleId();
            if (!seenRuleKeys.add(ruleKey)) {
                return new GateReason(
                    GateId.G05,
                    "DUPLICATE_GATE_RULE",
                    "Duplicate plugin GateCheck rule registered: " + ruleKey,
                    singletonMap("ruleKey", ruleKey));
            }

            GateDecision decision;
            try {
                decision = check.evaluate(context);
            } catch (RuntimeException ex) {
                if (!previewOnly) {
                    recordUncaughtError(request, "GATE_RULE_EXCEPTION:" + ruleKey, ex);
                }
                Map<String, String> measured = new LinkedHashMap<String, String>();
                measured.put("ruleKey", ruleKey);
                measured.put("exceptionType", ex.getClass().getName());
                measured.put("exceptionMessage", ex.getMessage() == null ? "" : ex.getMessage());
                return new GateReason(
                    GateId.G05,
                    "GATE_RULE_EXCEPTION",
                    "Plugin GateCheck threw an exception: " + ruleKey,
                    measured);
            }

            if (decision == null) {
                return new GateReason(
                    GateId.G05,
                    "GATE_RULE_NULL_DECISION",
                    "Plugin GateCheck returned null decision: " + ruleKey,
                    singletonMap("ruleKey", ruleKey));
            }

            if (!decision.isAllowed()) {
                GateReason raw = decision.reason().orElse(null);
                String reasonCode = (raw != null && !raw.reasonCode().trim().isEmpty()) ? raw.reasonCode() : ruleKey;
                String message = raw != null ? raw.message() : ("Rejected by plugin rule " + ruleKey);
                Map<String, String> measured = new LinkedHashMap<String, String>();
                measured.put("ruleKey", ruleKey);
                if (raw != null) {
                    measured.putAll(raw.measuredValues());
                }
                return new GateReason(GateId.G05, reasonCode, message, measured);
            }
        }
        return null;
    }

    private GateReason evaluateG06(ActionRequest request, long nowMonotonicNanos) {
        if (request.actionKind() == ActionKind.ACTIVE_PROBE) {
            ProbeQuotaDecision quota = activeProbePort.evaluateProbeQuota(request.targetRef(), nowMonotonicNanos);
            if (quota == null || !quota.adapterAvailable()) {
                return new GateReason(
                    GateId.G06,
                    "PROBE_ADAPTER_UNAVAILABLE",
                    "Active probe adapter is unavailable",
                    Collections.<String, String>emptyMap());
            }
            if (!quota.allowed()) {
                String code = quota.reasonCode().trim().isEmpty() ? "PROBE_LIMIT" : quota.reasonCode();
                return new GateReason(GateId.G06, code, quota.message(), quota.measuredValues());
            }
            return null;
        }

        if (request.containerSessionId().isPresent()) {
            Optional<ContainerSessionId> activeWindow = motorService.activeContainerSession();
            if (!activeWindow.isPresent() || !activeWindow.get().equals(request.containerSessionId().get())) {
                Map<String, String> measured = new LinkedHashMap<String, String>();
                measured.put("expectedContainerSession", request.containerSessionId().get().toString());
                measured.put("activeContainerSession", activeWindow.isPresent() ? activeWindow.get().toString() : "NONE");
                return new GateReason(
                    GateId.G06,
                    "WINDOW_CHANGED",
                    "Active container window session no longer matches request",
                    measured);
            }
        }

        MotorPrecheckResult precheck = motorService.evaluateFeasibility(request);
        if (precheck == null || !precheck.feasible()) {
            String code = (precheck == null || precheck.reasonCode().trim().isEmpty())
                ? "MOTOR_INFEASIBLE"
                : precheck.reasonCode();
            String msg = precheck == null ? "Motor feasibility precheck returned null" : precheck.message();
            Map<String, String> measured = precheck == null
                ? Collections.<String, String>emptyMap()
                : precheck.measuredValues();
            return new GateReason(GateId.G06, code, msg, measured);
        }
        return null;
    }

    private GateReason evaluateG07Preconditions(
        ActionRequest request,
        RuntimeGateContext runtimeContext,
        WorldKey worldKey,
        Set<ResourceKey> canonicalResources,
        ResourceLockHandle acquiredLock,
        long nowMonotonicNanos) {
        if (runtimeContext.isEmergencyStopped()) {
            return new GateReason(
                GateId.G07,
                "EMERGENCY_STOPPED",
                "Emergency stop triggered before permit issuance",
                singletonMap("emergencyStopped", "true"));
        }
        if (runtimeContext.isPlayerTakeoverActive()) {
            return new GateReason(
                GateId.G07,
                "PLAYER_TAKEOVER",
                "Player takeover detected before permit issuance",
                singletonMap("playerTakeover", "true"));
        }
        Optional<SessionId> activeSession = runtimeContext.activeSessionId();
        if (!activeSession.isPresent() || !activeSession.get().equals(request.targetRef().sessionId())) {
            return new GateReason(
                GateId.G07,
                "SESSION_STALE",
                "Session invalidated before permit issuance",
                Collections.<String, String>emptyMap());
        }
        boolean isDerivedProbe = request.actionKind() == ActionKind.ACTIVE_PROBE;
        if (!runtimeContext.isTaskGenerationActiveForGate(request.taskId(), request.generation(), isDerivedProbe)) {
            return new GateReason(
                GateId.G07,
                "TASK_REVOKED",
                "Task generation revoked before permit issuance",
                Collections.<String, String>emptyMap());
        }
        if (request.deadlineMonotonicNanos() > 0L && nowMonotonicNanos > request.deadlineMonotonicNanos()) {
            return new GateReason(
                GateId.G07,
                "DEADLINE_EXCEEDED",
                "Request deadline expired before permit issuance",
                Collections.<String, String>emptyMap());
        }

        // Re-check volatile spatial authorization (A02: permission revoked while waiting).
        SpatialAccessDecision access = perception.evaluateSpatialAccess(
            request.targetRef(),
            request.requiredCapability());
        if (access == null || !access.allowed()) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("capability", request.requiredCapability().name());
            if (access != null) {
                measured.put("perceptionReason", access.reasonCode());
            }
            return new GateReason(
                GateId.G07,
                "ACCESS_DENIED",
                "Spatial authorization was revoked prior to G07 permit issuance",
                measured);
        }

        // Re-check target instance identity (A02: target block replaced before G07).
        Optional<TargetRef> resolvedOpt = perception.resolveTarget(
            request.targetRef().dimensionId(),
            request.targetRef().position(),
            request.targetRef().endpointId().orElse(null));
        if (!resolvedOpt.isPresent() || resolvedOpt.get().instanceVersion() != request.targetRef().instanceVersion()) {
            Map<String, String> measured = new LinkedHashMap<String, String>();
            measured.put("expectedInstanceVersion", String.valueOf(request.targetRef().instanceVersion()));
            measured.put(
                "actualInstanceVersion",
                resolvedOpt.isPresent() ? String.valueOf(resolvedOpt.get().instanceVersion()) : "ABSENT");
            return new GateReason(
                GateId.G07,
                "REQUEST_CHANGED",
                "Target instance changed prior to G07 permit issuance",
                measured);
        }

        // Re-check container window binding if required.
        if (request.containerSessionId().isPresent()) {
            Optional<ContainerSessionId> activeWindow = motorService.activeContainerSession();
            if (!activeWindow.isPresent() || !activeWindow.get().equals(request.containerSessionId().get())) {
                return new GateReason(
                    GateId.G07,
                    "WINDOW_CHANGED",
                    "Container session changed prior to G07 permit issuance",
                    Collections.<String, String>emptyMap());
            }
        }

        // Re-check lock integrity and absence of new unresolved restrictions.
        if (!lockManager.isHandleActive(acquiredLock)
            || restrictionRegistry.findAnyRestriction(worldKey, canonicalResources).isPresent()) {
            return new GateReason(
                GateId.G07,
                "PERMIT_INVALID",
                "Resource lock or restriction state changed prior to G07 permit issuance",
                Collections.<String, String>emptyMap());
        }

        // Re-check diagnostics health before committing issuance.
        DiagnosticsHealthSnapshot health = diagnosticsSink.health();
        if (health == null || !health.canAcceptNewActions()) {
            return new GateReason(
                GateId.G07,
                "DIAGNOSTICS_DEGRADED",
                "Diagnostics became degraded prior to G07 permit issuance",
                Collections.<String, String>emptyMap());
        }

        return null;
    }

    private GateEvaluationResult rejectAndCleanup(
        ActionRequest request,
        List<GateId> passedGates,
        GateReason reason,
        ResourceLockHandle acquiredLock,
        boolean diagnosticsReserved) {
        if (acquiredLock != null) {
            lockManager.release(acquiredLock);
        }
        releaseDiagnosticsReservation(request, diagnosticsReserved);
        recordGateReject(request, reason);
        GateDecision decision = GateDecision.reject(reason.gateId(), passedGates, reason);
        return GateEvaluationResult.rejected(decision);
    }

    private void releaseDiagnosticsReservation(ActionRequest request, boolean diagnosticsReserved) {
        if (!diagnosticsReserved) {
            return;
        }
        try {
            diagnosticsSink.releaseUnusedReservation(request.actionId());
        } catch (RuntimeException ignored) {
            // Cleanup must never fail the caller.
        }
    }

    private void recordGateReject(ActionRequest request, GateReason reason) {
        try {
            long seq = idGenerator.nextEventSequence();
            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("gateId", reason.gateId().name());
            details.put("actionKind", request.actionKind().name());
            details.put("targetPos", request.targetRef().position().toString());
            details.put("resourceKey", request.targetRef().resourceKey().toString());
            details.put("pluginId", request.pluginId());
            details.putAll(reason.measuredValues());

            diagnosticsSink.record(DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                DiagCategory.GATE_REJECT,
                DiagSeverity.WARN)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .sessionId(request.targetRef().sessionId())
                .dimensionId(request.targetRef().dimensionId())
                .taskId(request.taskId())
                .taskGeneration(request.generation())
                .stepId(request.stepId())
                .actionId(request.actionId())
                .reasonCode(reason.reasonCode())
                .message(reason.message())
                .details(details)
                .build());
        } catch (RuntimeException ignored) {
            // Diagnostics failure must not break gate rejection or leave locks uncleared.
        }
    }

    private void recordUncaughtError(ActionRequest request, String reasonCode, RuntimeException ex) {
        try {
            long seq = idGenerator.nextEventSequence();
            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("exceptionType", ex.getClass().getName());
            details.put("exceptionMessage", ex.getMessage() == null ? "" : ex.getMessage());
            diagnosticsSink.record(DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                DiagCategory.UNCAUGHT_ERROR,
                DiagSeverity.ERROR)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .sessionId(request.targetRef().sessionId())
                .dimensionId(request.targetRef().dimensionId())
                .taskId(request.taskId())
                .taskGeneration(request.generation())
                .stepId(request.stepId())
                .actionId(request.actionId())
                .reasonCode(reasonCode)
                .message(ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage())
                .details(details)
                .build());
        } catch (RuntimeException ignored) {
            // Diagnostics failure must not swallow the safe rejection.
        }
    }

    private int resolveLeaseDurationTicks(ActionRequest request) {
        String raw = request.parameters().get("maxDurationTicks");
        if (raw != null) {
            try {
                int parsed = Integer.parseInt(raw.trim());
                if (parsed >= 1) {
                    return parsed;
                }
            } catch (NumberFormatException ignored) {
                // Fall back to configured default.
            }
        }
        return config.defaultLeaseDurationTicks();
    }

    private static EvidenceValue<?> extractTelemetryField(TargetTelemetrySnapshot telemetry, String fieldName) {
        if ("chunkLoaded".equals(fieldName)) {
            return telemetry.chunkLoaded();
        }
        if ("targetPresent".equals(fieldName)) {
            return telemetry.targetPresent();
        }
        if ("active".equals(fieldName)) {
            return telemetry.active();
        }
        if ("allowedToWork".equals(fieldName)) {
            return telemetry.allowedToWork();
        }
        if ("energyStored".equals(fieldName)) {
            return telemetry.energyStored();
        }
        if ("energyCapacity".equals(fieldName)) {
            return telemetry.energyCapacity();
        }
        if ("progressTicks".equals(fieldName)) {
            return telemetry.progressTicks();
        }
        if ("maxProgressTicks".equals(fieldName)) {
            return telemetry.maxProgressTicks();
        }
        return telemetry.attributes().get(fieldName);
    }

    private static GateId nextGateAfter(GateId gate) {
        GateId[] all = GateId.values();
        int idx = gate.ordinal() + 1;
        return idx < all.length ? all[idx] : GateId.G07;
    }

    private static Map<String, String> singletonMap(String k, String v) {
        Map<String, String> map = new LinkedHashMap<String, String>(1);
        map.put(k, v);
        return map;
    }

    private static String joinCsv(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    private static final class G02Outcome {

        private final boolean budgetReserved;
        private final GateReason rejectReason;

        private G02Outcome(boolean budgetReserved, GateReason rejectReason) {
            this.budgetReserved = budgetReserved;
            this.rejectReason = rejectReason;
        }
    }

    private static final class G04Outcome {

        private final GateDecisionStatus status;
        private final GateReason reason;
        private final boolean passiveCrosshairMatch;

        private G04Outcome(GateDecisionStatus status, GateReason reason, boolean passiveCrosshairMatch) {
            this.status = status;
            this.reason = reason;
            this.passiveCrosshairMatch = passiveCrosshairMatch;
        }

        private static G04Outcome allow() {
            return new G04Outcome(GateDecisionStatus.ALLOW, null, false);
        }

        private static G04Outcome reject(GateReason reason) {
            return new G04Outcome(GateDecisionStatus.REJECT, reason, false);
        }

        private static G04Outcome defer(GateReason reason, boolean passiveCrosshairMatch) {
            return new G04Outcome(GateDecisionStatus.DEFER_FOR_REFRESH, reason, passiveCrosshairMatch);
        }
    }

    static final class TelemetryCheckResult {

        final boolean satisfied;
        final String reasonCode;
        final List<String> unknownFields;
        final List<String> staleFields;
        final boolean conflicting;
        final String message;

        private TelemetryCheckResult(
            boolean satisfied,
            String reasonCode,
            List<String> unknownFields,
            List<String> staleFields,
            boolean conflicting,
            String message) {
            this.satisfied = satisfied;
            this.reasonCode = reasonCode;
            this.unknownFields = unknownFields;
            this.staleFields = staleFields;
            this.conflicting = conflicting;
            this.message = message;
        }

        static TelemetryCheckResult satisfied() {
            return new TelemetryCheckResult(
                true,
                "",
                Collections.<String>emptyList(),
                Collections.<String>emptyList(),
                false,
                "");
        }

        static TelemetryCheckResult missing(
            String reasonCode,
            List<String> unknownFields,
            List<String> staleFields,
            boolean conflicting,
            String message) {
            return new TelemetryCheckResult(false, reasonCode, unknownFields, staleFields, conflicting, message);
        }
    }

    private static final class DefaultGateCheckContext implements GateCheckContext {

        private final ActionRequest request;
        private final WorldPerception perception;
        private final boolean previewOnly;
        private final long nowMonotonicNanos;

        private DefaultGateCheckContext(
            ActionRequest request,
            WorldPerception perception,
            boolean previewOnly,
            long nowMonotonicNanos) {
            this.request = request;
            this.perception = perception;
            this.previewOnly = previewOnly;
            this.nowMonotonicNanos = nowMonotonicNanos;
        }

        @Override
        public ActionRequest request() {
            return request;
        }

        @Override
        public WorldPerception perception() {
            return perception;
        }

        @Override
        public boolean isPreviewOnly() {
            return previewOnly;
        }

        @Override
        public long nowMonotonicNanos() {
            return nowMonotonicNanos;
        }
    }
}
