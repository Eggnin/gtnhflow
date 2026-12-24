package com.gtnhflow.platform.motor.nav;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;

import com.gtnhflow.api.internal.motor.ControlLeaseReport;
import com.gtnhflow.api.internal.motor.ControlLeaseState;
import com.gtnhflow.api.internal.motor.MotorPrecheckResult;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.permit.LeaseRenewalStatus;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.FaceObstructionState;
import com.gtnhflow.platform.motor.MotorClock;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.MotorPlayerController;
import com.gtnhflow.platform.motor.MotorReasonCodes;
import com.gtnhflow.platform.motor.MotorWorldTopology;

/**
 * Lease-driven continuous navigation, smooth turning, and sustained physical input controller
 * (specs/platform-motor.md §1, specs/platform-core.md §2.1, M05).
 *
 * <p>Executes under short-period {@link ControlLease}s (typically 10–20 ticks), renewing
 * lightweightly via the injected renewal callback on long walks without
 * per-tick gate/log spam, and releases ALL simulated inputs immediately on expiry, emergency stop,
 * path blockage, or session invalidation. Manual input yields the controls without ending the lease.
 */
public final class ContinuousLeaseController {

    private static final float MAX_TURN_DEGREES_PER_TICK = 18.0F;
    private static final float LOOK_TOLERANCE_DEGREES = 3.5F;
    private static final int STEP_STUCK_LIMIT_TICKS = 40;
    private static final double OFF_PATH_DIST_SQ = 3.2D * 3.2D;
    private static final double WAYPOINT_ARRIVAL_RADIUS = 0.35D;
    private static final long NANOS_PER_TICK = 50_000_000L;

    private final MotorClock clock;
    private final MotorPlayerController playerController;
    private final ReachabilityAnalyzer reachabilityAnalyzer;
    private final DiagnosticsSink diagnosticsSink;
    private final BiFunction<ControlLease, Long, LeaseRenewalStatus> renewLease;
    private final Set<String> startedLeases = new HashSet<String>();

    private ActiveLeaseSession activeSession;
    private long eventSeq;
    private String priorDiagnosticsFailure;

    public ContinuousLeaseController(
        MotorClock clock,
        MotorPlayerController playerController,
        ReachabilityAnalyzer reachabilityAnalyzer,
        DiagnosticsSink diagnosticsSink,
        BiFunction<ControlLease, Long, LeaseRenewalStatus> renewLease) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.playerController = Objects.requireNonNull(playerController, "playerController");
        this.reachabilityAnalyzer = Objects.requireNonNull(reachabilityAnalyzer, "reachabilityAnalyzer");
        this.diagnosticsSink = diagnosticsSink;
        this.renewLease = renewLease;
    }

    public boolean hasActiveLease() {
        return activeSession != null;
    }

    /**
     * Evaluates G06 physical feasibility for continuous lease actions ({@code MOVE_TO_TARGET},
     * {@code LOOK_AT_TARGET}, {@code CONTINUOUS_INTERACT}).
     */
    public MotorPrecheckResult evaluateFeasibility(ActionRequest request) {
        if (!playerController.isWorldLoaded()) {
            return new MotorPrecheckResult(
                false,
                MotorReasonCodes.NAV_UNLOADED_CHUNK,
                "Client world is not loaded",
                Collections.<String, String>emptyMap());
        }

        if (activeSession != null) {
            return new MotorPrecheckResult(false, MotorReasonCodes.LEASE_ACTIVE, "控制权已占用", Collections.emptyMap());
        }
        if (!supported(request.actionKind())) {
            return new MotorPrecheckResult(false, MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH,
                "未验证持续交互，禁止模拟攻击或使用", Collections.emptyMap());
        }
        BlockPos3 target = request.targetRef().position();
        BlockPos3 feet = playerController.playerFeet();
        MotorPlayerController.Vec3d eye = playerController.playerEyePosition();
        MotorWorldTopology topology = playerController.captureTopologySnapshot(target, 4);
        BlockFace preferredFace = parseFace(request.parameters().get(MotorParameterKeys.INTERACT_FACE));
        double reach = playerController.effectiveReach(request.parameters());
        if (reach <= 0 || (preferredFace == null && request.parameters().containsKey(MotorParameterKeys.INTERACT_FACE))) {
            return new MotorPrecheckResult(false, MotorReasonCodes.INVALID_PARAMETERS, "触距或目标面无效", Collections.emptyMap());
        }
        boolean allowFlight = parseBoolean(request.parameters().get(MotorParameterKeys.ALLOW_FLIGHT), true);
        boolean exactDestination = parseBoolean(request.parameters().get(MotorParameterKeys.EXACT_DESTINATION), false);
        boolean requireOpenLid = parseBoolean(request.parameters().get(MotorParameterKeys.REQUIRE_OPEN_LID), false);

        if (request.actionKind() == ActionKind.LOOK_AT_TARGET) {
            if (!topology.isLoaded(target.x(), target.z()) || !topology.isLoaded(feet.x(), feet.z())) {
                return new MotorPrecheckResult(
                    false,
                    MotorReasonCodes.NAV_UNLOADED_CHUNK,
                    "Target chunk is unloaded for LOOK_AT_TARGET",
                    Collections.<String, String>emptyMap());
            }
            return new MotorPrecheckResult(true, "", "LOOK_AT_TARGET feasible", Collections.<String, String>emptyMap());
        }

        // MOVE_TO_TARGET
        ReachabilityAnalyzer.ReachabilityReport plan = reachabilityAnalyzer.planNavigationToTarget(
            topology,
            feet,
            eye,
            target,
            preferredFace,
            reach,
            allowFlight,
            exactDestination,
            requireOpenLid,
            Collections.<Long, Map<Long, Double>>emptyMap());
        if (!plan.reachableNow() && !plan.pathAvailable()) {
            return new MotorPrecheckResult(
                false,
                plan.reasonCode(),
                plan.message(),
                plan.toMeasuredValues());
        }
        return new MotorPrecheckResult(true, "", plan.message(), plan.toMeasuredValues());
    }

    /**
     * Starts or renews a continuous control lease.
     */
    public ControlLeaseReport startOrContinueLease(ControlLease lease) {
        Objects.requireNonNull(lease, "lease");
        long now = clock.monotonicNanos();

        if (activeSession != null) {
            if (activeSession.lease.equals(lease)) {
                // Repeat delivery is idempotent and cannot extend the deadline.
                return buildLeaseReport(lease, ControlLeaseState.ACTIVE, MotorReasonCodes.LEASE_ACTIVE,
                    "租约仍在运行", activeSession.startPos, playerController.playerFeet(), activeSession.closestPos,
                    activeSession.heightDelta(), activeSession.lastFaces, now);
            }
            return blocked(lease, MotorReasonCodes.LEASE_ACTIVE, "禁止替换其他活动租约", now);
        }
        if (!supported(lease.actionKind())) {
            return blocked(lease, MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH, "未验证的持续交互", now);
        }
        if (!startedLeases.add(lease.leaseId()) || lease.isExpiredAt(now) || now < lease.issuedAtMonotonicNanos()) {
            return buildLeaseReport(lease, ControlLeaseState.EXPIRED, MotorReasonCodes.LEASE_EXPIRED,
                "租约已使用或超出有效期", null, null, null, null, Collections.emptyMap(), now);
        }
        if (!playerController.isWorldLoaded()) {
            return buildLeaseReport(
                lease,
                ControlLeaseState.BLOCKED,
                MotorReasonCodes.NAV_UNLOADED_CHUNK,
                "Client world is not loaded",
                null,
                null,
                null,
                null,
                Collections.<BlockFace, FaceObstructionState>emptyMap(),
                now);
        }

        BlockPos3 startFeet = playerController.playerFeet();
        BlockPos3 target = lease.targetRef().position();
        BlockFace preferredFace = parseFace(lease.stopConditions().get(MotorParameterKeys.INTERACT_FACE));
        double reach = playerController.effectiveReach(lease.stopConditions());
        if (reach <= 0 || (preferredFace == null && lease.stopConditions().containsKey(MotorParameterKeys.INTERACT_FACE))) {
            return blocked(lease, MotorReasonCodes.INVALID_PARAMETERS, "触距或目标面无效", now);
        }
        boolean allowFlight = parseBoolean(lease.stopConditions().get(MotorParameterKeys.ALLOW_FLIGHT), true);
        boolean exactDestination = parseBoolean(lease.stopConditions().get(MotorParameterKeys.EXACT_DESTINATION), false);
        boolean requireOpenLid = parseBoolean(lease.stopConditions().get(MotorParameterKeys.REQUIRE_OPEN_LID), false);

        if (lease.actionKind() == ActionKind.MOVE_TO_TARGET) {
            MotorWorldTopology topology = playerController.captureTopologySnapshot(target, 4);
            ReachabilityAnalyzer.ReachabilityReport plan = reachabilityAnalyzer.planNavigationToTarget(
                topology,
                startFeet,
                playerController.playerEyePosition(),
                target,
                preferredFace,
                reach,
                allowFlight,
                exactDestination,
                requireOpenLid,
                Collections.<Long, Map<Long, Double>>emptyMap());

            if (plan.reachableNow() && stableHeight(topology, allowFlight)) {
                recordNavTrace(lease, MotorReasonCodes.LEASE_COMPLETED, "Already at reachable vantage for " + target, 0);
                return buildLeaseReport(
                    lease,
                    ControlLeaseState.COMPLETED,
                    MotorReasonCodes.LEASE_COMPLETED,
                    plan.message(),
                    startFeet,
                    startFeet,
                    startFeet,
                    Integer.valueOf(plan.heightDelta()),
                    plan.faceObstructions(),
                    now);
            }

            if (!plan.pathAvailable() || !plan.pathResult().isPresent()) {
                playerController.releaseAllSimulatedInputs(plan.reasonCode());
                recordNavTrace(lease, plan.reasonCode(), plan.message(), 0);
                return buildLeaseReport(
                    lease,
                    ControlLeaseState.BLOCKED,
                    plan.reasonCode(),
                    plan.message(),
                    plan.startPosition(),
                    startFeet,
                    plan.closestPosition(),
                    Integer.valueOf(plan.heightDelta()),
                    plan.faceObstructions(),
                    now);
            }

            activeSession = new ActiveLeaseSession(
                lease,
                startFeet,
                target,
                preferredFace,
                reach,
                allowFlight,
                exactDestination,
                requireOpenLid,
                plan.pathResult().get(),
                plan.faceObstructions(),
                lease.expiresAtMonotonicNanos());
            recordNavTrace(
                lease,
                MotorReasonCodes.LEASE_ACTIVE,
                "Started MOVE_TO_TARGET lease with " + plan.pathResult().get().length() + " waypoints",
                0);
            return buildLeaseReport(
                lease,
                ControlLeaseState.ACTIVE,
                MotorReasonCodes.LEASE_ACTIVE,
                "Navigation lease active",
                startFeet,
                startFeet,
                startFeet,
                Integer.valueOf(target.y() - startFeet.y()),
                plan.faceObstructions(),
                now);
        }

        // LOOK_AT_TARGET
        MotorWorldTopology topology = playerController.captureTopologySnapshot(target, 2);
        if (!topology.isLoaded(target.x(), target.z()) || !topology.isLoaded(startFeet.x(), startFeet.z())) {
            return blocked(lease, MotorReasonCodes.NAV_UNLOADED_CHUNK, "玩家或目标区块未加载", now);
        }
        Map<BlockFace, FaceObstructionState> faces = reachabilityAnalyzer.inspectSixFaces(topology, target);
        activeSession = new ActiveLeaseSession(
            lease,
            startFeet,
            target,
            preferredFace,
            reach,
            allowFlight,
            exactDestination,
            requireOpenLid,
            null,
            faces,
            lease.expiresAtMonotonicNanos());
        recordNavTrace(lease, MotorReasonCodes.LEASE_ACTIVE, "Started " + lease.actionKind() + " lease", 0);
        return buildLeaseReport(
            lease,
            ControlLeaseState.ACTIVE,
            MotorReasonCodes.LEASE_ACTIVE,
            lease.actionKind() + " lease active",
            startFeet,
            startFeet,
            startFeet,
            Integer.valueOf(target.y() - startFeet.y()),
            faces,
            now);
    }

    /**
     * Advances the active continuous lease by one client tick, returning a terminal
     * {@link ControlLeaseReport} when the lease finishes, blocks, expires, or is taken over.
     */
    public ControlLeaseReport onClientTick(long nowMonotonicNanos) {
        if (activeSession == null) {
            return null;
        }
        ActiveLeaseSession session = activeSession;
        try {
            return advance(session, Math.max(nowMonotonicNanos, clock.monotonicNanos()));
        } catch (RuntimeException failure) {
            if (activeSession != session) {
                throw failure;
            }
            return terminateLease(session, ControlLeaseState.BLOCKED, MotorReasonCodes.NAV_PATH_BLOCKED,
                "移动或采样异常 " + failure.getClass().getSimpleName(), nowMonotonicNanos);
        }
    }

    private ControlLeaseReport advance(ActiveLeaseSession session, long nowMonotonicNanos) {
        ControlLease lease = session.lease;

        // Manual input never relaxes session, ownership or renewal checks.
        if (!playerController.isWorldLoaded()) {
            return terminateLease(
                session,
                ControlLeaseState.BLOCKED,
                MotorReasonCodes.NAV_UNLOADED_CHUNK,
                "Client world unloaded during continuous control lease",
                nowMonotonicNanos);
        }

        // 2. Check lease time / tick budget and perform lightweight renewal when approaching expiry
        session.totalTicks++;
        session.ticksSinceLastRenewal++;
        boolean nearExpiry = nowMonotonicNanos >= session.currentDeadlineNanos - NANOS_PER_TICK
            || session.ticksSinceLastRenewal >= lease.maxDurationTicks();

        if (nearExpiry) {
            if (renewLease != null && nowMonotonicNanos <= session.currentDeadlineNanos) {
                LeaseRenewalStatus renewal;
                try {
                    renewal = renewLease.apply(lease, nowMonotonicNanos);
                } catch (RuntimeException failure) {
                    return activeSession == session ? terminateLease(session, ControlLeaseState.EXPIRED,
                        MotorReasonCodes.LEASE_CONDITION_DEVIATED, "续租异常 " + failure.getClass().getSimpleName(),
                        nowMonotonicNanos) : null;
                }
                // Runtime can synchronously revoke this lease and release inputs in the callback.
                if (activeSession != session) {
                    return null;
                }
                if (renewal == LeaseRenewalStatus.RENEWED) {
                    session.currentDeadlineNanos = nowMonotonicNanos
                        + (long) lease.maxDurationTicks() * NANOS_PER_TICK;
                    session.ticksSinceLastRenewal = 0;
                    session.renewalCount++;
                    // Log only every 5th renewal to keep 100+ tick navigation quiet (M05)
                    if (session.renewalCount == 1 || (session.renewalCount % 5) == 0) {
                        recordNavTrace(
                            lease,
                            "LEASE_RENEWED",
                            "Lease renewed #" + session.renewalCount + " at tick " + session.totalTicks,
                            session.totalTicks);
                    }
                } else {
                    ControlLeaseState state = mapRenewalFailure(renewal);
                    String reason = renewal == LeaseRenewalStatus.REVOKED_EMERGENCY_STOP
                        ? MotorReasonCodes.EMERGENCY_STOPPED
                        : (renewal == LeaseRenewalStatus.REVOKED_PLAYER_TAKEOVER
                            ? MotorReasonCodes.PLAYER_TAKEOVER
                            : MotorReasonCodes.LEASE_EXPIRED);
                    return terminateLease(session, state, reason, "Lease renewal denied: " + renewal, nowMonotonicNanos);
                }
            } else {
                return terminateLease(
                    session,
                    ControlLeaseState.EXPIRED,
                    MotorReasonCodes.LEASE_EXPIRED,
                    "Continuous control lease expired without renewal",
                    nowMonotonicNanos);
            }
        }

        if (activeSession != session) {
            return null;
        }
        if (clock.monotonicNanos() > session.currentDeadlineNanos) {
            return terminateLease(session, ControlLeaseState.EXPIRED, MotorReasonCodes.LEASE_EXPIRED,
                "续租后已超过控制期限", clock.monotonicNanos());
        }
        boolean yielding = session.yieldThisTick || playerController.hasManualPlayerInput();
        session.yieldThisTick = false;
        if (yielding) {
            releaseForPlayer(session);
            return null;
        }
        if (playerController.currentOpenWindowId() != 0 || !SlotSnapshot.empty(0).equals(playerController.readCursorSlot())) {
            return terminateLease(session, ControlLeaseState.BLOCKED,
                MotorReasonCodes.WINDOW_CHANGED, "窗口或临时持物已变化，停止本次移动", nowMonotonicNanos);
        }
        session.yielding = false;
        // Revalidate the path before writing movement or rotation after a yield.
        if (lease.actionKind() == ActionKind.LOOK_AT_TARGET) {
            return tickLookAtTarget(session, nowMonotonicNanos);
        }
        return tickMoveToTarget(session, nowMonotonicNanos);
    }

    /** Immediate input handoff for a camera delta or a foreground screen. */
    public void yieldForPlayerInput() {
        ActiveLeaseSession session = activeSession;
        if (session != null) {
            session.yieldThisTick = true;
            releaseForPlayer(session);
        }
    }

    private void releaseForPlayer(ActiveLeaseSession session) {
        if (!session.yielding) {
            playerController.releaseAllSimulatedInputs("PLAYER_INPUT");
            session.yielding = true;
            recordNavTrace(session.lease, "INPUT_YIELDED", "保留任务并让出移动和视角输入", session.totalTicks);
        }
    }

    /** The issuer owns settlement of this revocation. Never echo a second lease transition. */
    public void revokeTask(SessionId sessionId, TaskId taskId, TaskGeneration generation, String reason) {
        ActiveLeaseSession session = activeSession;
        if (session == null || !session.lease.sessionId().equals(sessionId)
            || !session.lease.taskId().equals(taskId) || !session.lease.generation().equals(generation)) return;
        activeSession = null;
        playerController.releaseAllSimulatedInputs(reason == null ? "TASK_REVOKED" : reason);
        recordNavTrace(session.lease, "TASK_REVOKED", "任务代次已撤销，已释放本次租约输入", session.totalTicks);
    }

    /**
     * Immediately stops all simulated inputs and clears any active lease (e.g. emergency stop or
     * session invalidation). Never depends on diagnostics health.
     */
    public ControlLeaseReport releaseAllSimulatedInputs(String reason) {
        String effectiveReason = (reason == null || reason.trim().isEmpty())
            ? MotorReasonCodes.EMERGENCY_STOPPED
            : reason.trim();
        ActiveLeaseSession session = activeSession;
        activeSession = null;
        playerController.releaseAllSimulatedInputs(effectiveReason);

        if (session == null) {
            return null;
        }
        long now = clock.monotonicNanos();
        ControlLeaseState state = MotorReasonCodes.PLAYER_TAKEOVER.equals(effectiveReason)
            ? ControlLeaseState.REVOKED_PLAYER_TAKEOVER
            : MotorReasonCodes.EMERGENCY_STOPPED.equals(effectiveReason) ? ControlLeaseState.REVOKED_EMERGENCY_STOP
            : ControlLeaseState.EXPIRED;
        BlockPos3 current = playerController.isWorldLoaded() ? playerController.playerFeet() : session.closestPos;
        return buildLeaseReport(
            session.lease,
            state,
            effectiveReason,
            "Simulated inputs released: " + effectiveReason,
            session.startPos,
            current,
            session.closestPos,
            Integer.valueOf(session.targetPos.y() - session.closestPos.y()),
            session.lastFaces,
            now);
    }

    public void onSessionInvalidated(String reason) {
        startedLeases.clear();
        releaseAllSimulatedInputs(reason == null ? MotorReasonCodes.SESSION_STALE : reason);
    }

    private ControlLeaseReport tickLookAtTarget(ActiveLeaseSession session, long now) {
        MotorWorldTopology topology = playerController.captureTopologySnapshot(session.targetPos, 2);
        BlockPos3 feet = playerController.playerFeet();
        if (!topology.isLoaded(session.targetPos.x(), session.targetPos.z()) || !topology.isLoaded(feet.x(), feet.z())) {
            return terminateLease(session, ControlLeaseState.BLOCKED, MotorReasonCodes.NAV_UNLOADED_CHUNK,
                "玩家或目标区块已卸载", now);
        }
        if (clock.monotonicNanos() > session.currentDeadlineNanos) {
            return terminateLease(session, ControlLeaseState.EXPIRED, MotorReasonCodes.LEASE_EXPIRED,
                "采样后已超过控制期限", clock.monotonicNanos());
        }
        MotorPlayerController.Vec3d eye = playerController.playerEyePosition();
        Rotation desired = lookAtTargetFace(eye, session.targetPos, session.preferredFace);
        if (session.lease.stopConditions().containsKey("aimAtInventorySlot")) {
            MotorPlayerController.Vec3d point = playerController.blockTransfers().flatMap(
                transport -> transport.aim(session.lease.targetRef(),session.lease.stopConditions())).orElse(null);
            if (point == null) return terminateLease(session,ControlLeaseState.BLOCKED,
                MotorReasonCodes.NAV_PATH_BLOCKED,"无法确认抽屉格子的可见命中点",now);
            desired = Rotation.lookAt(eye.x(),eye.y(),eye.z(),point.x(),point.y(),point.z());
        }
        playerController.applySmoothLook(desired, MAX_TURN_DEGREES_PER_TICK);
        if (playerController.playerRotation().isCloseTo(desired, LOOK_TOLERANCE_DEGREES)) {
            return terminateLease(
                session,
                ControlLeaseState.COMPLETED,
                MotorReasonCodes.LEASE_COMPLETED,
                "Smoothly aligned view with target " + session.targetPos,
                now);
        }
        return null;
    }

    // GTNHRTS PathExecutor: crossing the right block while jumping or falling is not arrival.
    private boolean stableHeight(MotorWorldTopology topology, boolean allowFlight) {
        return playerController.isOnGround() || playerController.isInWater() || playerController.isOnLadder()
            || (allowFlight && topology.canPlayerLegallyFly() && playerController.isNativeFlying());
    }

    private ControlLeaseReport tickMoveToTarget(ActiveLeaseSession session, long now) {
        BlockPos3 feet = playerController.playerFeet();
        MotorPlayerController.Vec3d exact = playerController.playerExactPosition();
        session.updateClosest(feet);

        // Check if already reached destination / unobstructed eye-line reach
        PathResult path = session.path;
        MotorWorldTopology localTopo = playerController.captureTopologySnapshot(session.targetPos, 2);
        if (!localTopo.isLoaded(feet.x(), feet.z()) || !localTopo.isLoaded(session.targetPos.x(), session.targetPos.z())) {
            return terminateLease(session, ControlLeaseState.BLOCKED, MotorReasonCodes.NAV_UNLOADED_CHUNK,
                "玩家或目标区块已卸载", now);
        }
        boolean canStopHere = NavigationGoal.canStopAt(localTopo, feet.x(), feet.y(), feet.z(), session.allowFlight);
        boolean stable = stableHeight(localTopo, session.allowFlight);
        if (!canStopHere && feet.equals(path.destination())) {
            return terminateLease(session, ControlLeaseState.BLOCKED, MotorReasonCodes.NAV_PATH_BLOCKED,
                "路径终点已不能停留 " + feet, now);
        }
        if (!session.exactDestination) {
            ReachabilityAnalyzer.ReachabilityReport direct = reachabilityAnalyzer.evaluateDirectInteraction(
                localTopo,
                feet,
                playerController.playerEyePosition(),
                session.targetPos,
                session.preferredFace,
                ReachabilityAnalyzer.safeReach(Math.min(session.reachDistance,
                    playerController.effectiveReach(session.lease.stopConditions()))),
                session.requireOpenLid);
            session.lastFaces = direct.faceObstructions();
            if (MotorReasonCodes.NAV_ALL_FACES_BLOCKED.equals(direct.reasonCode())
                || MotorReasonCodes.NAV_CHEST_LID_BLOCKED.equals(direct.reasonCode())) {
                return terminateLease(session, ControlLeaseState.BLOCKED, direct.reasonCode(), direct.message(), now);
            }
            if (stable && canStopHere && direct.reachableNow()) {
                return terminateLease(
                    session,
                    ControlLeaseState.COMPLETED,
                    MotorReasonCodes.LEASE_COMPLETED,
                    "Reached unobstructed eye-line vantage at " + feet,
                    now);
            }
        } else if (stable && canStopHere && feet.equals(session.targetPos)) {
            return terminateLease(
                session,
                ControlLeaseState.COMPLETED,
                MotorReasonCodes.LEASE_COMPLETED,
                "Reached exact destination " + session.targetPos,
                now);
        }

        if (!stable && feet.equals(path.destination())) {
            if (++session.ticksOnWaypoint > STEP_STUCK_LIMIT_TICKS) {
                return terminateLease(session, ControlLeaseState.BLOCKED, MotorReasonCodes.NAV_STUCK,
                    "等待落地超时 " + feet, now);
            }
            playerController.releaseAllSimulatedInputs("等待落地");
            return null;
        }

        // Advance waypoint index when close to upcoming waypoint
        while (stable && session.waypointIndex < path.length() - 1) {
            BlockPos3 nextPos = path.positions().get(session.waypointIndex + 1);
            double horizDist = Math.hypot(exact.x() - (nextPos.x() + 0.5D), exact.z() - (nextPos.z() + 0.5D));
            boolean yMatched = Math.abs(exact.y() - nextPos.y()) <= 0.6D || feet.y() == nextPos.y();
            if (yMatched && horizDist <= WAYPOINT_ARRIVAL_RADIUS) {
                session.waypointIndex++;
                session.ticksOnWaypoint = 0;
            } else {
                break;
            }
        }

        if (session.waypointIndex >= path.length() - 1) {
            return terminateLease(session, ControlLeaseState.BLOCKED, MotorReasonCodes.NAV_NO_LOS,
                "已到达路径末端，但实际站位或视线未通过复核", now);
        }

        BlockPos3 src = path.positions().get(session.waypointIndex);
        BlockPos3 dst = path.positions().get(session.waypointIndex + 1);
        MoveType move = path.moves().get(session.waypointIndex);

        // Do not continue along a path after geometry, availability or flight rights change.
        if (!localTopo.isLoaded(src.x(), src.z()) || !localTopo.isLoaded(dst.x(), dst.z())) {
            return terminateLease(session, ControlLeaseState.BLOCKED, MotorReasonCodes.NAV_UNLOADED_CHUNK,
                "下一步区块已卸载", now);
        }
        MoveType.MoveResult step = new MoveType.MoveResult();
        move.evaluate(localTopo, src.x(), src.y(), src.z(), session.allowFlight, step);
        if (step.cost >= ActionCosts.COST_INF || step.x != dst.x() || step.y != dst.y() || step.z != dst.z()) {
            return terminateLease(session, ControlLeaseState.BLOCKED, MotorReasonCodes.NAV_PATH_BLOCKED,
                "下一步不可通行 " + dst, now);
        }
        session.ticksOnWaypoint++;
        double distToSrcSq = distSq(exact, src);
        double distToDstSq = distSq(exact, dst);
        boolean offPath = Math.min(distToSrcSq, distToDstSq) > OFF_PATH_DIST_SQ;
        boolean stuck = session.ticksOnWaypoint > STEP_STUCK_LIMIT_TICKS;

        if (offPath || stuck) {
            return terminateLease(session, ControlLeaseState.BLOCKED,
                stuck ? MotorReasonCodes.NAV_STUCK : MotorReasonCodes.NAV_OFF_PATH, "移动受阻或偏离路径 " + dst, now);
        }

        if (clock.monotonicNanos() > session.currentDeadlineNanos) {
            return terminateLease(session, ControlLeaseState.EXPIRED, MotorReasonCodes.LEASE_EXPIRED,
                "采样后已超过控制期限", clock.monotonicNanos());
        }
        // Apply smooth turning & legal movement inputs for current step
        applyStepInputs(session, exact, dst, move);
        return null;
    }

    private void applyStepInputs(
        ActiveLeaseSession session,
        MotorPlayerController.Vec3d exact,
        BlockPos3 dst,
        MoveType move) {
        playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.MOVE_FORWARD, false);
        playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.MOVE_BACK, false);
        playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.MOVE_LEFT, false);
        playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.MOVE_RIGHT, false);
        playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.JUMP, false);
        playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.SNEAK, false);
        playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.SPRINT, false);

        double targetX = dst.x() + 0.5D;
        double targetY = dst.y() + 1.62D;
        double targetZ = dst.z() + 0.5D;
        Rotation desiredLook = Rotation.lookAt(exact.x(), exact.y() + 1.62D, exact.z(), targetX, targetY, targetZ);
        playerController.applySmoothLook(desiredLook, MAX_TURN_DEGREES_PER_TICK);

        if (move == MoveType.CLIMB_UP) {
            playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.MOVE_FORWARD, true);
            playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.JUMP, true);
            return;
        }
        if (move == MoveType.CLIMB_DOWN) {
            playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.MOVE_BACK, true);
            return;
        }
        if (move == MoveType.FLIGHT_UP) {
            playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.JUMP, true);
            return;
        }
        if (move == MoveType.FLIGHT_DOWN) {
            playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.SNEAK, true);
            return;
        }

        if (!playerController.playerRotation().isCloseTo(desiredLook, MAX_TURN_DEGREES_PER_TICK)) {
            return;
        }
        playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.MOVE_FORWARD, true);
        if (move.dy > 0 && (playerController.isOnGround() || playerController.isInWater())) {
            playerController.setSimulatedInput(MotorPlayerController.SimulatedInput.JUMP, true);
        }
    }

    private ControlLeaseReport terminateLease(
        ActiveLeaseSession session,
        ControlLeaseState state,
        String reasonCode,
        String message,
        long now) {
        activeSession = null;
        playerController.releaseAllSimulatedInputs(reasonCode);

        BlockPos3 current = playerController.isWorldLoaded() ? playerController.playerFeet() : session.closestPos;
        recordNavTrace(session.lease, reasonCode, message, session.totalTicks);
        return buildLeaseReport(
            session.lease,
            state,
            reasonCode,
            message,
            session.startPos,
            current,
            session.closestPos,
            Integer.valueOf(session.targetPos.y() - session.closestPos.y()),
            session.lastFaces,
            now);
    }

    private void recordNavTrace(ControlLease lease, String reasonCode, String message, int ticks) {
        if (diagnosticsSink == null) {
            return;
        }
        try {
            long seq = ++eventSeq;
            Map<String, String> details = new LinkedHashMap<String, String>();
            if (priorDiagnosticsFailure != null) {
                details.put("priorDiagnosticsFailure", priorDiagnosticsFailure);
                priorDiagnosticsFailure = null;
            }
            details.put("leaseId", lease.leaseId());
            details.put("actionKind", lease.actionKind().name());
            details.put("targetPos", lease.targetRef().position().toString());
            details.put("elapsedTicks", String.valueOf(ticks));
            diagnosticsSink.record(DiagnosticsEvent.builder(
                "motor-nav-" + seq,
                "platform-motor",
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
        } catch (RuntimeException failure) {
            priorDiagnosticsFailure = failure.getClass().getSimpleName();
        }
    }

    private static ControlLeaseReport buildLeaseReport(
        ControlLease lease,
        ControlLeaseState state,
        String reasonCode,
        String message,
        BlockPos3 startPos,
        BlockPos3 currentPos,
        BlockPos3 closestPos,
        Integer heightDelta,
        Map<BlockFace, FaceObstructionState> faces,
        long now) {
        return new ControlLeaseReport(
            lease.leaseId(),
            lease.taskId(),
            lease.generation(),
            lease.actionKind(),
            state,
            reasonCode,
            message,
            startPos,
            currentPos,
            closestPos,
            heightDelta,
            faces,
            now);
    }

    private static ControlLeaseState mapRenewalFailure(LeaseRenewalStatus status) {
        if (status == LeaseRenewalStatus.REVOKED_EMERGENCY_STOP) {
            return ControlLeaseState.REVOKED_EMERGENCY_STOP;
        }
        if (status == LeaseRenewalStatus.REVOKED_PLAYER_TAKEOVER) {
            return ControlLeaseState.REVOKED_PLAYER_TAKEOVER;
        }
        return ControlLeaseState.EXPIRED;
    }

    private static Rotation lookAtTargetFace(MotorPlayerController.Vec3d eye, BlockPos3 target, BlockFace face) {
        double fx = target.x() + 0.5D + (face != null ? face.dx() * 0.45D : 0.0D);
        double fy = target.y() + 0.5D + (face != null ? face.dy() * 0.45D : 0.0D);
        double fz = target.z() + 0.5D + (face != null ? face.dz() * 0.45D : 0.0D);
        return Rotation.lookAt(eye.x(), eye.y(), eye.z(), fx, fy, fz);
    }

    private static double distSq(MotorPlayerController.Vec3d exact, BlockPos3 pos) {
        double dx = exact.x() - (pos.x() + 0.5D);
        double dy = exact.y() - pos.y();
        double dz = exact.z() - (pos.z() + 0.5D);
        return dx * dx + dy * dy + dz * dz;
    }

    private static BlockFace parseFace(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return BlockFace.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static boolean supported(ActionKind kind) {
        return kind == ActionKind.MOVE_TO_TARGET || kind == ActionKind.LOOK_AT_TARGET;
    }

    private static ControlLeaseReport blocked(ControlLease lease, String reason, String message, long now) {
        return buildLeaseReport(lease, ControlLeaseState.BLOCKED, reason, message,
            null, null, null, null, Collections.emptyMap(), now);
    }

    private static boolean parseBoolean(String raw, boolean fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        return Boolean.parseBoolean(raw.trim());
    }

    private static final class ActiveLeaseSession {

        final ControlLease lease;
        final BlockPos3 startPos;
        final BlockPos3 targetPos;
        final BlockFace preferredFace;
        final double reachDistance;
        final boolean allowFlight;
        final boolean exactDestination;
        final boolean requireOpenLid;
        final PathResult path;
        Map<BlockFace, FaceObstructionState> lastFaces;
        long currentDeadlineNanos;
        BlockPos3 closestPos;
        long closestDistSq;
        int waypointIndex;
        int ticksOnWaypoint;
        int ticksSinceLastRenewal;
        int totalTicks;
        int renewalCount;
        boolean yieldThisTick;
        boolean yielding;

        ActiveLeaseSession(
            ControlLease lease,
            BlockPos3 startPos,
            BlockPos3 targetPos,
            BlockFace preferredFace,
            double reachDistance,
            boolean allowFlight,
            boolean exactDestination,
            boolean requireOpenLid,
            PathResult path,
            Map<BlockFace, FaceObstructionState> lastFaces,
            long currentDeadlineNanos) {
            this.lease = lease;
            this.startPos = startPos;
            this.targetPos = targetPos;
            this.preferredFace = preferredFace;
            this.reachDistance = reachDistance;
            this.allowFlight = allowFlight;
            this.exactDestination = exactDestination;
            this.requireOpenLid = requireOpenLid;
            this.path = path;
            this.lastFaces = lastFaces == null
                ? Collections.<BlockFace, FaceObstructionState>emptyMap()
                : lastFaces;
            this.currentDeadlineNanos = currentDeadlineNanos;
            this.closestPos = startPos;
            this.closestDistSq = startPos.distanceSquaredTo(targetPos);
        }

        void updateClosest(BlockPos3 current) {
            long d = current.distanceSquaredTo(targetPos);
            if (d < closestDistSq) {
                closestDistSq = d;
                closestPos = current;
            }
        }

        Integer heightDelta() {
            return Integer.valueOf(targetPos.y() - closestPos.y());
        }
    }
}
