package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.internal.motor.MotorService;
import com.gtnhflow.api.internal.motor.MotorTaskRevocation;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.AtomicResourceScope;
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

    private final RuntimeFaults faults;
    private final RuntimeClock clock;
    private final RuntimeIdGenerator idGenerator;
    private final RuntimeConfig config;
    private final MotorService motorService;
    private final DiagnosticsSink diagnosticsSink;
    private RuntimeAuthorizationView authView;

    private final Thread clientThread = Thread.currentThread();
    // G07 and consumption are synchronous. Only the current handoff may hold a permit.
    private ActionPermit handoff;
    private String lastConsumedToken;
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
        this.faults = new RuntimeFaults(clock, idGenerator, diagnosticsSink);
    }

    void bindAuthorizationView(RuntimeAuthorizationView authView) {
        this.authView = Objects.requireNonNull(authView, "authView");
    }

    void requireClientThread() {
        if (Thread.currentThread() != clientThread) {
            throw new IllegalStateException("授权操作只能在客户端主线程执行");
        }
    }

    @Override
    public ActionPermit issueAtomicPermit(ActionRequest request, long nowMonotonicNanos) {
        throw new UnsupportedOperationException("G07 必须提供已核验的资源范围");
    }

    @Override
    public ActionPermit issueAtomicPermit(ActionRequest request, AtomicResourceScope resources, long nowMonotonicNanos) {
        requireClientThread();
        long ttl = config.atomicPermitTtlNanos();
        long expiry = nowMonotonicNanos > Long.MAX_VALUE - ttl ? Long.MAX_VALUE : nowMonotonicNanos + ttl;
        if (request.deadlineMonotonicNanos() > 0L) {
            expiry = Math.min(expiry, request.deadlineMonotonicNanos());
        }
        if (handoff != null) {
            ActionPermit abandoned = handoff;
            handoff = null;
            recordPermitReject(abandoned, "PERMIT_REVOKED", "前一次许可未当次消费，已作废");
        }
        handoff = new ActionPermit(idGenerator.nextPermitToken(), request, resources, nowMonotonicNanos, expiry);
        return handoff;
    }

    @Override
    public ControlLease issueControlLease(
        ActionRequest request,
        int maxDurationTicks,
        Map<String, String> stopConditions,
        long nowMonotonicNanos) {
        requireClientThread();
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
        requireClientThread();
        if (permit == null) {
            recordPermitReject(null, "PERMIT_INVALID", "Null ActionPermit");
            return false;
        }
        if (permit != handoff) {
            boolean replay = permit.permitToken().equals(lastConsumedToken);
            recordPermitReject(permit, replay ? "PERMIT_REPLAYED" : "PERMIT_INVALID",
                replay ? "一次性许可已消费" : "许可不属于当前签发");
            return false;
        }
        handoff = null;
        if (permit.isExpiredAt(nowMonotonicNanos)) {
            recordPermitReject(permit, "PERMIT_EXPIRED", "ActionPermit expired prior to consumption");
            return false;
        }
        if (authView != null) {
            if (authView.isEmergencyStopped()) {
                recordPermitReject(permit, "EMERGENCY_STOPPED", "Emergency stop active during permit consumption");
                return false;
            }
            if (authView.isPlayerTakeoverActive()) {
                recordPermitReject(permit, "PLAYER_TAKEOVER", "Player takeover active during permit consumption");
                return false;
            }
            Optional<SessionId> activeSession = authView.activeSessionId();
            if (!activeSession.isPresent() || !activeSession.get().equals(permit.sessionId())) {
                recordPermitReject(permit, "SESSION_STALE", "Session changed prior to permit consumption");
                return false;
            }
            if (!authView.isTaskGenerationValid(permit.taskId(), permit.generation())) {
                recordPermitReject(permit, "TASK_REVOKED", "Task generation revoked prior to permit consumption");
                return false;
            }
        }

        lastConsumedToken = permit.permitToken();
        return true;
    }

    @Override
    public LeaseRenewalStatus renewLease(ControlLease lease, long nowMonotonicNanos) {
        requireClientThread();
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
            recordLeaseEvent(lease, "LEASE_NOT_ACTIVE", "忽略已失效的续租，保留当前任务控制权");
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
        requireClientThread();
        if (leaseId == null || leaseId.trim().isEmpty()) {
            return;
        }
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "LEASE_REVOKED" : reason.trim();
        LeaseRecord removed = activeLeases.remove(leaseId.trim());
        if (removed != null) {
            removed.revoked = true;
            releaseLeaseControl(removed.lease, effectiveReason);
            recordLeaseEvent(removed.lease, effectiveReason, "Continuous control lease revoked");
            notifyLeaseRevoked(removed.lease, effectiveReason);
        }
    }

    public boolean isLeaseActive(String leaseId) {
        LeaseRecord record = activeLeases.get(leaseId);
        return record != null && !record.revoked;
    }

    public List<ControlLease> expireOverdueLeases(long nowMonotonicNanos) {
        requireClientThread();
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
        requireClientThread();
        Objects.requireNonNull(taskId, "taskId");
        if (handoff != null && handoff.taskId().equals(taskId)) {
            handoff = null;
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
        requireClientThread();
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "REVOKED_ALL" : reason.trim();
        handoff = null;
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
        requireClientThread();
        LeaseRecord removed = activeLeases.remove(leaseId);
        if (removed != null) {
            removed.revoked = true;
        }
    }

    public Optional<String> lastControlFailure() {
        return Optional.ofNullable(faults.lastFailure());
    }

    public int activeLeaseCount() {
        return activeLeases.size();
    }

    private void notifyLeaseRevoked(ControlLease lease, String reason) {
        if (authView != null) {
            try {
                authView.onLeaseRevoked(lease, reason);
            } catch (RuntimeException | LinkageError failure) {
                faults.report("LEASE_REVOCATION_CALLBACK_FAILED", lease.sessionId(), failure);
            }
        }
    }

    void releaseLeaseControl(ControlLease lease, String reason) {
        if (motorService instanceof MotorTaskRevocation) {
            try {
                ((MotorTaskRevocation) motorService).revokeTask(
                    lease.sessionId(), lease.taskId(), lease.generation(), reason);
                return;
            } catch (RuntimeException | LinkageError failure) {
                faults.report("MOTOR_REVOCATION_FAILED", lease.sessionId(), failure);
            }
        }
        safeReleaseSimulatedInputs(reason);
    }

    private void safeReleaseSimulatedInputs(String reason) {
        try {
            motorService.releaseAllSimulatedInputs(reason);
        } catch (RuntimeException | LinkageError failure) {
            faults.report("INPUT_RELEASE_FAILED", null, failure);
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
