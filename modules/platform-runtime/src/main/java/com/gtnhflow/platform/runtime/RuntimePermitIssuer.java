package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.internal.motor.MotorService;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.permit.LeaseRenewalStatus;
import com.gtnhflow.api.internal.permit.PermitIssuer;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.ExecutionMode;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;

/**
 * Restricted permit & lease authority implementing {@link PermitIssuer} (ARCHITECTURE_RULES.md §5.2,
 * specs/platform-core.md §2.1, A02).
 *
 * <p>Atomic permits are strictly single-use and cannot be cached or replayed. Continuous control
 * leases support lightweight renewal without re-running G01-G07 and immediately release simulated
 * inputs when expired or revoked.
 */
public final class RuntimePermitIssuer implements PermitIssuer {

    /**
     * Read-only validation view supplied by {@code RuntimeTaskKernel} for permit consumption and
     * lightweight lease renewal.
     */
    public interface RuntimeAuthorizationView {

        Optional<SessionId> activeSessionId();

        boolean isEmergencyStopped();

        boolean isPlayerTakeoverActive();

        boolean isTaskGenerationValid(TaskId taskId, TaskGeneration generation);

        boolean isLeaseConditionStillValid(ControlLease lease, AccessCapability requiredCapability);

        void onLeaseRevoked(ControlLease lease, String reason);
    }

    private final RuntimeClock clock;
    private final RuntimeIdGenerator idGenerator;
    private final RuntimeConfig config;
    private final MotorService motorService;
    private final DiagnosticsSink diagnosticsSink;
    private RuntimeAuthorizationView authView;

    private final Map<String, PermitRecord> issuedPermits = new LinkedHashMap<String, PermitRecord>();
    private final Map<String, LeaseRecord> activeLeases = new LinkedHashMap<String, LeaseRecord>();

    public RuntimePermitIssuer(
        RuntimeClock clock,
        RuntimeIdGenerator idGenerator,
        RuntimeConfig config,
        MotorService motorService,
        DiagnosticsSink diagnosticsSink) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.config = Objects.requireNonNull(config, "config");
        this.motorService = Objects.requireNonNull(motorService, "motorService");
        this.diagnosticsSink = Objects.requireNonNull(diagnosticsSink, "diagnosticsSink");
    }

    void bindAuthorizationView(RuntimeAuthorizationView authView) {
        this.authView = Objects.requireNonNull(authView, "authView");
    }

    @Override
    public ActionPermit issueAtomicPermit(ActionRequest request, long nowMonotonicNanos) {
        Objects.requireNonNull(request, "request");
        if (request.executionMode() != ExecutionMode.ATOMIC_PERMIT) {
            throw new IllegalArgumentException("Cannot issue atomic permit for " + request.executionMode());
        }
        long expiresAt = nowMonotonicNanos + config.atomicPermitTtlNanos();
        if (request.deadlineMonotonicNanos() > 0L && request.deadlineMonotonicNanos() < expiresAt) {
            expiresAt = Math.max(nowMonotonicNanos, request.deadlineMonotonicNanos());
        }

        ActionPermit permit = new ActionPermit(
            idGenerator.nextPermitToken(),
            request.actionId(),
            request.targetRef().sessionId(),
            request.taskId(),
            request.generation(),
            request.actionKind(),
            request.targetRef(),
            request.containerSessionId().orElse(null),
            request.parameters(),
            nowMonotonicNanos,
            expiresAt);

        issuedPermits.put(permit.permitToken(), new PermitRecord(permit));
        return permit;
    }

    @Override
    public ControlLease issueControlLease(
        ActionRequest request,
        int maxDurationTicks,
        Map<String, String> stopConditions,
        long nowMonotonicNanos) {
        Objects.requireNonNull(request, "request");
        if (request.executionMode() != ExecutionMode.CONTINUOUS_LEASE) {
            throw new IllegalArgumentException("Cannot issue control lease for " + request.executionMode());
        }
        if (maxDurationTicks < 1) {
            throw new IllegalArgumentException("maxDurationTicks must be >= 1, got " + maxDurationTicks);
        }

        int boundedTicks = Math.min(config.defaultLeaseDurationTicks(), maxDurationTicks);
        long expiresAt = leaseExpiry(nowMonotonicNanos, boundedTicks, request.deadlineMonotonicNanos());

        ControlLease lease = new ControlLease(
            idGenerator.nextLeaseId(),
            request.targetRef().sessionId(),
            request.taskId(),
            request.generation(),
            request.actionKind(),
            request.targetRef(),
            boundedTicks,
            nowMonotonicNanos,
            expiresAt,
            stopConditions);

        activeLeases.put(lease.leaseId(), new LeaseRecord(lease, request));
        return lease;
    }

    private static long leaseExpiry(long now, int ticks, long requestDeadline) {
        long duration = ticks * RuntimeConfig.NANOS_PER_TICK;
        long end = now > Long.MAX_VALUE - duration ? Long.MAX_VALUE : now + duration;
        return requestDeadline > 0L ? Math.min(end, requestDeadline) : end;
    }

    @Override
    public boolean consumePermit(ActionPermit permit, long nowMonotonicNanos) {
        if (permit == null) {
            recordPermitReject(null, "PERMIT_INVALID", "Null ActionPermit");
            return false;
        }
        PermitRecord record = issuedPermits.get(permit.permitToken());
        if (record == null || !record.permit.equals(permit)) {
            recordPermitReject(permit, "PERMIT_INVALID", "Unrecognized or forged ActionPermit");
            return false;
        }
        if (record.consumed) {
            recordPermitReject(permit, "PERMIT_REPLAYED", "ActionPermit already consumed and cannot be replayed");
            return false;
        }
        if (record.revoked) {
            recordPermitReject(permit, "PERMIT_REVOKED", "ActionPermit was revoked before consumption");
            return false;
        }
        if (permit.isExpiredAt(nowMonotonicNanos)) {
            record.revoked = true;
            recordPermitReject(permit, "PERMIT_EXPIRED", "ActionPermit expired prior to consumption");
            return false;
        }
        if (authView != null) {
            if (authView.isEmergencyStopped()) {
                record.revoked = true;
                recordPermitReject(permit, "EMERGENCY_STOPPED", "Emergency stop active during permit consumption");
                return false;
            }
            if (authView.isPlayerTakeoverActive()) {
                record.revoked = true;
                recordPermitReject(permit, "PLAYER_TAKEOVER", "Player takeover active during permit consumption");
                return false;
            }
            Optional<SessionId> activeSession = authView.activeSessionId();
            if (!activeSession.isPresent() || !activeSession.get().equals(permit.sessionId())) {
                record.revoked = true;
                recordPermitReject(permit, "SESSION_STALE", "Session changed prior to permit consumption");
                return false;
            }
            if (!authView.isTaskGenerationValid(permit.taskId(), permit.generation())) {
                record.revoked = true;
                recordPermitReject(permit, "TASK_REVOKED", "Task generation revoked prior to permit consumption");
                return false;
            }
        }

        record.consumed = true;
        return true;
    }

    @Override
    public LeaseRenewalStatus renewLease(ControlLease lease, long nowMonotonicNanos) {
        Objects.requireNonNull(lease, "lease");
        LeaseRecord record = activeLeases.get(lease.leaseId());

        if (authView != null) {
            if (authView.isEmergencyStopped()) {
                revokeLease(lease.leaseId(), "EMERGENCY_STOPPED");
                return LeaseRenewalStatus.REVOKED_EMERGENCY_STOP;
            }
            if (authView.isPlayerTakeoverActive()) {
                revokeLease(lease.leaseId(), "PLAYER_TAKEOVER");
                return LeaseRenewalStatus.REVOKED_PLAYER_TAKEOVER;
            }
            Optional<SessionId> activeSession = authView.activeSessionId();
            if (!activeSession.isPresent() || !activeSession.get().equals(lease.sessionId())) {
                revokeLease(lease.leaseId(), "SESSION_STALE");
                return LeaseRenewalStatus.REVOKED_SESSION_STALE;
            }
        }

        if (record == null || record.revoked || !record.lease.equals(lease)) {
            safeReleaseSimulatedInputs("LEASE_NOT_ACTIVE:" + lease.leaseId());
            return LeaseRenewalStatus.REVOKED_CONDITION_DEVIATED;
        }

        if (record.isExpiredAt(nowMonotonicNanos)) {
            revokeLease(lease.leaseId(), "LEASE_EXPIRED");
            return LeaseRenewalStatus.REVOKED_CONDITION_DEVIATED;
        }

        if (authView != null) {
            if (!authView.isTaskGenerationValid(lease.taskId(), lease.generation())
                || !authView.isLeaseConditionStillValid(lease, record.requiredCapability)) {
                revokeLease(lease.leaseId(), "LEASE_CONDITION_DEVIATED");
                return LeaseRenewalStatus.REVOKED_CONDITION_DEVIATED;
            }
        }

        record.currentExpiresAtNanos = leaseExpiry(nowMonotonicNanos, lease.maxDurationTicks(), record.requestDeadline);
        recordLeaseEvent(lease, "LEASE_RENEWED", "Continuous control lease renewed");
        return LeaseRenewalStatus.RENEWED;
    }

    @Override
    public void revokeLease(String leaseId, String reason) {
        if (leaseId == null || leaseId.trim().isEmpty()) {
            return;
        }
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "LEASE_REVOKED" : reason.trim();
        LeaseRecord removed = activeLeases.remove(leaseId.trim());
        if (removed != null) {
            removed.revoked = true;
            safeReleaseSimulatedInputs(effectiveReason);
            recordLeaseEvent(removed.lease, effectiveReason, "Continuous control lease revoked");
            notifyLeaseRevoked(removed.lease, effectiveReason);
        }
    }

    public boolean isLeaseActive(String leaseId) {
        LeaseRecord record = activeLeases.get(leaseId);
        return record != null && !record.revoked;
    }

    public List<ControlLease> expireOverdueLeases(long nowMonotonicNanos) {
        if (activeLeases.isEmpty()) {
            return Collections.emptyList();
        }
        List<ControlLease> expired = new ArrayList<ControlLease>();
        List<String> overdueIds = new ArrayList<String>();
        for (LeaseRecord record : activeLeases.values()) {
            if (!record.revoked && record.isExpiredAt(nowMonotonicNanos)) {
                overdueIds.add(record.lease.leaseId());
                expired.add(record.lease);
            }
        }
        for (String id : overdueIds) {
            revokeLease(id, "LEASE_EXPIRED");
        }
        return expired;
    }

    public void revokeAllForTask(TaskId taskId, String reason) {
        Objects.requireNonNull(taskId, "taskId");
        for (PermitRecord record : issuedPermits.values()) {
            if (!record.consumed && record.permit.taskId().equals(taskId)) {
                record.revoked = true;
            }
        }
        List<String> leaseIds = new ArrayList<String>();
        for (LeaseRecord record : activeLeases.values()) {
            if (record.lease.taskId().equals(taskId)) {
                leaseIds.add(record.lease.leaseId());
            }
        }
        for (String leaseId : leaseIds) {
            revokeLease(leaseId, reason);
        }
    }

    public void revokeAll(String reason) {
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "REVOKED_ALL" : reason.trim();
        for (PermitRecord record : issuedPermits.values()) {
            if (!record.consumed) {
                record.revoked = true;
            }
        }
        List<LeaseRecord> snapshot = new ArrayList<LeaseRecord>(activeLeases.values());
        activeLeases.clear();
        for (LeaseRecord record : snapshot) {
            record.revoked = true;
        }
        // Always release simulated inputs unconditionally during global revocation.
        safeReleaseSimulatedInputs(effectiveReason);
        for (LeaseRecord record : snapshot) {
            recordLeaseEvent(record.lease, effectiveReason, "Lease revoked by global stop/invalidation");
            notifyLeaseRevoked(record.lease, effectiveReason);
        }
    }

    public void clearCompletedLease(String leaseId) {
        LeaseRecord removed = activeLeases.remove(leaseId);
        if (removed != null) {
            removed.revoked = true;
        }
    }

    public int activeLeaseCount() {
        return activeLeases.size();
    }

    private void notifyLeaseRevoked(ControlLease lease, String reason) {
        if (authView != null) {
            try {
                authView.onLeaseRevoked(lease, reason);
            } catch (RuntimeException ignored) {
                // Cleanup hook exceptions must never block revocation or input release.
            }
        }
    }

    private void safeReleaseSimulatedInputs(String reason) {
        try {
            motorService.releaseAllSimulatedInputs(reason);
        } catch (RuntimeException ignored) {
            // Best-effort safety guard; never leave caller crashed during revocation.
        }
    }

    private void recordPermitReject(ActionPermit permit, String reasonCode, String message) {
        try {
            long seq = idGenerator.nextEventSequence();
            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("gateId", "G07");
            if (permit != null) {
                details.put("permitToken", permit.permitToken());
                details.put("actionKind", permit.actionKind().name());
                TargetRef target = permit.targetRef();
                details.put("targetPos", target.position().toString());
                details.put("resourceKey", target.resourceKey().toString());
            }
            DiagnosticsEvent.Builder builder = DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                DiagCategory.GATE_REJECT,
                DiagSeverity.WARN)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .reasonCode(reasonCode)
                .message(message)
                .details(details);
            if (permit != null) {
                builder.sessionId(permit.sessionId())
                    .dimensionId(permit.targetRef().dimensionId())
                    .taskId(permit.taskId())
                    .taskGeneration(permit.generation())
                    .actionId(permit.actionId());
            }
            diagnosticsSink.record(builder.build());
        } catch (RuntimeException ignored) {
            // Diagnostics errors must never break permit rejection.
        }
    }

    private void recordLeaseEvent(ControlLease lease, String reasonCode, String message) {
        try {
            long seq = idGenerator.nextEventSequence();
            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("leaseId", lease.leaseId());
            details.put("actionKind", lease.actionKind().name());
            details.put("targetPos", lease.targetRef().position().toString());
            diagnosticsSink.record(DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                DiagCategory.NAV_TRACE,
                DiagSeverity.INFO)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .sessionId(lease.sessionId())
                .dimensionId(lease.targetRef().dimensionId())
                .taskId(lease.taskId())
                .taskGeneration(lease.generation())
                .reasonCode(reasonCode)
                .message(message)
                .details(details)
                .build());
        } catch (RuntimeException ignored) {
            // Diagnostics failure must never block lease revocation or input release.
        }
    }

    private static final class PermitRecord {

        private final ActionPermit permit;
        private boolean consumed;
        private boolean revoked;

        private PermitRecord(ActionPermit permit) {
            this.permit = permit;
        }
    }

    private static final class LeaseRecord {

        private final ControlLease lease;
        private final AccessCapability requiredCapability;
        private final long requestDeadline;
        private long currentExpiresAtNanos;
        private boolean revoked;

        private LeaseRecord(ControlLease lease, ActionRequest request) {
            this.lease = lease;
            this.requiredCapability = request.requiredCapability();
            this.requestDeadline = request.deadlineMonotonicNanos();
            this.currentExpiresAtNanos = lease.expiresAtMonotonicNanos();
        }

        private boolean isExpiredAt(long now) {
            // The motor may renew on the last tick of a period, but never at the hard request deadline.
            return now > currentExpiresAtNanos || (requestDeadline > 0L && now >= requestDeadline);
        }
    }
}
