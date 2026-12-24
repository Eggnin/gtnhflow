package com.gtnhflow.platform.motor;

import static com.gtnhflow.api.internal.motor.ControlLeaseState.*;
import static com.gtnhflow.platform.motor.MotorParameterKeys.*;
import static com.gtnhflow.platform.motor.MotorReasonCodes.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Collections;
import java.util.Map;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.motor.MotorPrecheckResult;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.permit.LeaseRenewalStatus;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.motor.container.FourFactorWindowVerifier;

final class MotorM05NavigationTest {

    private final MotorTestHarness.FakeMotorClock clock = new MotorTestHarness.FakeMotorClock();
    private final MotorTestHarness.GridWorldTopology world = new MotorTestHarness.GridWorldTopology()
        .withFlatFloor(63, -4, 4, -4, 58);
    private final MotorTestHarness.FakeMotorPlayerController player = new MotorTestHarness.FakeMotorPlayerController(world);
    private final MotorTestHarness.RecordingDiagnosticsSink sink = new MotorTestHarness.RecordingDiagnosticsSink();
    private final MotorTestHarness.RecordingMotorReportListener listener = new MotorTestHarness.RecordingMotorReportListener();
    private final MotorTestHarness.FakePermitIssuer issuer = new MotorTestHarness.FakePermitIssuer();
    private final SessionId session = new SessionId("world");
    private final TaskId task = new TaskId("move");
    private final BlockPos3 goal = new BlockPos3(0, 64, 49);
    private final BlockPos3 chest = new BlockPos3(2, 64, 0);
    private BiFunction<ControlLease, Long, LeaseRenewalStatus> renew = issuer::renewLease;
    private final PlatformMotorService motor = new PlatformMotorService(clock, player, sink,
        (lease, now) -> renew.apply(lease, now), Collections.emptyList());

    MotorM05NavigationTest() {
        motor.setReportListener(listener);
        motor.onSessionStarted(session, new DimensionId(0), clock.epochMillis());
    }

    private ActionRequest move(BlockPos3 target, boolean exact) {
        return MotorTestHarness.leaseRequest("move-" + target.z(), task, ActionKind.MOVE_TO_TARGET,
            MotorTestHarness.target(session, target, target.toString()), Collections.singletonMap(EXACT_DESTINATION, String.valueOf(exact)));
    }

    private ActionRequest open(Map<String, String> parameters) {
        return MotorTestHarness.atomicRequest("open", task, ActionKind.OPEN_CONTAINER,
            MotorTestHarness.target(session, chest, "chest"), null, parameters);
    }

    private ControlLease start() {
        return start(move(goal, true));
    }

    private ControlLease start(ActionRequest request) {
        assertTrue(motor.evaluateFeasibility(request).feasible());
        ControlLease lease = MotorTestHarness.leaseFrom("first", request, 20, clock);
        assertEquals(ACTIVE, motor.startOrContinueLease(lease).state());
        return lease;
    }

    private void tick() {
        clock.advanceTicks(1);
        motor.onClientTick(clock.monotonicNanos());
        player.simulateOneWalkTickToward(0.25);
    }

    @Test
    void exactStartInsideGateCannotSettle() {
        world.markDoorway(0, 64, 0);
        assertEquals(NAV_PATH_BLOCKED, motor.evaluateFeasibility(move(player.feet, true)).reasonCode());
    }

    @Test
    void visibleTargetRequiresLeavingDoorwayFirst() {
        world.markDoorway(0, 65, 0);
        start(move(chest, false));
        tick();
        assertTrue(listener.leaseReports.isEmpty());
        player.moveTo(1.5, 64, 0.5);
        tick();
        assertEquals(COMPLETED, listener.leaseReports.get(0).state());
        assertTrue(player.activeInputs.isEmpty());
    }

    @Test
    void lostSupportAtExactDestinationStopsAndReleases() {
        start(move(new BlockPos3(0, 64, 1), true));
        tick();
        assertFalse(player.activeInputs.isEmpty());
        player.moveTo(0.5, 64, 1.5);
        player.topology = new MotorTestHarness.GridWorldTopology().withSolid(0, 63, 0);
        tick();
        assertEquals(BLOCKED, listener.leaseReports.get(0).state());
        assertEquals(NAV_PATH_BLOCKED, listener.leaseReports.get(0).reasonCode());
        assertTrue(player.activeInputs.isEmpty());
    }

    @Test
    void airborneStartWaitsForActualLandingBeforeReportingVisibleTarget() {
        player.onGround = false;
        player.moveTo(0.5, 64.4, 0.5);
        start(move(chest, false));
        tick();
        assertTrue(listener.leaseReports.isEmpty());
        assertTrue(player.activeInputs.isEmpty());
        player.moveTo(0.5, 64, 0.5);
        player.onGround = true;
        tick();
        assertEquals(COMPLETED, listener.leaseReports.get(0).state());
    }

    @Test
    void fallingThroughExactDestinationDoesNotSettleUntilGrounded() {
        BlockPos3 target = new BlockPos3(0, 64, 1);
        start(move(target, true));
        tick();
        player.onGround = false;
        player.moveTo(0.5, 64.25, 1.5);
        tick();
        assertTrue(listener.leaseReports.isEmpty());
        assertTrue(player.activeInputs.isEmpty());
        player.onGround = true;
        player.moveTo(target);
        tick();
        assertEquals(COMPLETED, listener.leaseReports.get(0).state());
    }

    @Test
    void alreadyFlyingLegallyCanSettleWithoutGroundContact() {
        player.onGround = false;
        player.moveTo(0.5, 67, 0.5);
        world.withLegalFlight(true);
        assertExactArrival();
    }

    @Test
    void ladderSupportsArrivalWithoutGroundContact() {
        player.onGround = false;
        player.moveTo(0.5, 67, 0.5);
        world.withLadder(0, 67, 0);
        assertExactArrival();
    }

    @Test
    void stillWaterSupportsArrivalWithoutGroundContact() {
        player.onGround = false;
        player.moveTo(0.5, 65, 0.5);
        world.markWater(new BlockPos3(0, 64, 0));
        world.markWater(player.feet);
        assertExactArrival();
    }

    private void assertExactArrival() {
        ActionRequest request = move(player.feet, true);
        assertTrue(motor.evaluateFeasibility(request).feasible());
        assertEquals(COMPLETED, motor.startOrContinueLease(MotorTestHarness.leaseFrom("air", request, 20, clock)).state());
    }

    @Test
    void losingFlightBeforeAnAirborneStopCannotCompleteExactMove() {
        world.withLegalFlight(true);
        BlockPos3 above = new BlockPos3(0, 65, 0);
        start(move(above, true));
        player.moveTo(above);
        world.withLegalFlight(false);
        tick();
        assertEquals(NAV_PATH_BLOCKED, listener.leaseReports.get(0).reasonCode());
        assertTrue(player.activeInputs.isEmpty());
    }

    @Test
    void wallAppearingAtLastWaypointInvalidatesPlannedEyeRay() {
        BlockPos3 target = new BlockPos3(0, 64, 6);
        BlockPos3 destination = motor.reachabilityAnalyzer().planNavigationToTarget(world, player.feet,
            player.playerEyePosition(), target, null, player.reachDistance, false, false, false, Collections.emptyMap())
            .pathResult().get().destination();
        start(move(target, false));
        for (int z = 1; z < destination.z(); z++) {
            player.moveTo(new BlockPos3(0, 64, z));
            tick();
        }
        player.moveTo(destination);
        world.withSolid(0, 64, 4).withSolid(0, 65, 4);
        tick();
        assertEquals(NAV_NO_LOS, listener.leaseReports.get(0).reasonCode());
        assertTrue(player.activeInputs.isEmpty());
    }

    @Test
    void hypotheticalCenterReachCannotMakeZeroLengthPathFeasible() {
        player.topology = new MotorTestHarness.GridWorldTopology().withSolid(0, 63, 0);
        player.moveTo(0.01, 64, 0.5);
        player.reachDistance = 2.35;
        assertFalse(motor.evaluateFeasibility(move(chest, false)).feasible());
    }

    @Test
    void wallBetweenEyesAndTargetRequiresAnotherVantage() {
        world.withSolid(1, 64, 0).withSolid(1, 65, 0);
        start(move(new BlockPos3(3, 64, 0), false));
        tick();
        assertTrue(listener.leaseReports.isEmpty());
    }

    @Test
    void longWalkRenewsWithoutPerTickLoggingOrRepeatedSettlement() {
        start();
        int ticks = 0;
        while (ticks < 240 && listener.leaseReports.isEmpty()) {
            tick();
            ticks++;
        }
        assertTrue(ticks > 100 && ticks < 240);
        assertEquals(1, listener.leaseReports.size());
        assertEquals(COMPLETED, listener.leaseReports.get(0).state());
        assertEquals(goal, player.playerFeet());
        assertEquals(10, issuer.renewCalls);
        assertTrue(sink.events.size() <= 5);
        assertTrue(player.activeInputs.isEmpty());
    }

    @Test
    void revokeOnlyMatchingLeaseAndIgnoreLateNotifications() {
        ControlLease first = start();
        tick();
        int releases = player.releaseInputsCallCount;
        motor.revokeTask(new SessionId("other"), task, first.generation(), "old world");
        motor.revokeTask(session, new TaskId("window"), first.generation(), "another task");
        motor.revokeTask(session, task, TaskGeneration.INITIAL.next(), "wrong generation");
        assertEquals(releases, player.releaseInputsCallCount);
        assertTrue(player.activeInputs.containsKey(MotorPlayerController.SimulatedInput.MOVE_FORWARD));
        motor.revokeTask(session, task, first.generation(), "cancel");
        motor.revokeTask(session, task, first.generation(), "duplicate");
        tick();
        assertEquals(releases + 1, player.releaseInputsCallCount);
        assertTrue(player.activeInputs.isEmpty());
        assertTrue(listener.leaseReports.isEmpty());
        assertEquals(0, player.windowClickCount);
        assertEquals(0, player.closeWindowCount);
    }

    @Test
    void secondTargetAndWindowNeverTakeOverFirstLease() {
        ControlLease first = start();
        tick();
        int releases = player.releaseInputsCallCount;
        ActionRequest other = move(new BlockPos3(0, 64, 8), true);
        assertEquals(LEASE_ACTIVE, motor.evaluateFeasibility(other).reasonCode());
        assertEquals(BLOCKED, motor.startOrContinueLease(MotorTestHarness.leaseFrom("second", other, 1, clock)).state());
        ActionRequest open = open(Collections.singletonMap(EXPECTED_CONTAINER_TYPE, "ContainerChest"));
        assertEquals(LEASE_ACTIVE, motor.evaluateFeasibility(open).reasonCode());
        assertEquals(ActionOutcomeState.NOT_SENT, motor.executeAtomic(MotorTestHarness.permitFrom(open, clock)).state());
        assertEquals(0, player.openRightClickCount);
        assertEquals(releases, player.releaseInputsCallCount);
        assertTrue(player.activeInputs.containsKey(MotorPlayerController.SimulatedInput.MOVE_FORWARD));
        tick();
        assertEquals(ACTIVE, motor.startOrContinueLease(first).state());
        assertTrue(listener.leaseReports.isEmpty());
    }

    @Test
    void synchronousRevocationDuringRenewalCannotResurrectInputsOrReportTwice() {
        renew = (lease, now) -> {
            motor.releaseAllSimulatedInputs(EMERGENCY_STOPPED);
            return LeaseRenewalStatus.RENEWED;
        };
        ControlLease first = start();
        for (int i = 0; i < 19; i++) tick();
        assertEquals(1, listener.leaseReports.size());
        assertEquals(REVOKED_EMERGENCY_STOP, listener.leaseReports.get(0).state());
        assertTrue(player.activeInputs.isEmpty());
        assertEquals(EXPIRED, motor.startOrContinueLease(first).state());
    }

    @Test
    void renewalExceptionReleasesInputs() {
        renew = (lease, now) -> { throw new IllegalStateException(); };
        start();
        for (int i = 0; i < 21; i++) tick();
        assertEquals(1, listener.leaseReports.size());
        assertEquals(EXPIRED, listener.leaseReports.get(0).state());
        assertTrue(player.activeInputs.isEmpty());
    }

    @Test
    void newObstacleStopsImmediately() {
        start();
        tick();
        world.withSolid(0, 64, 1);
        tick();
        assertTrue(player.activeInputs.isEmpty());
        assertEquals(NAV_PATH_BLOCKED, listener.leaseReports.get(0).reasonCode());
    }

    @Test
    void unavailableChunkAtEitherEndpointStopsMovement() {
        start();
        tick();
        world.withLoadedBounds(-4, 4, -4, 47);
        tick();
        assertTrue(player.activeInputs.isEmpty());
        assertEquals(NAV_UNLOADED_CHUNK, listener.leaseReports.get(0).reasonCode());
        world.withLoadedBounds(-4, 4, 2, 58);
        assertEquals(NAV_UNLOADED_CHUNK, motor.evaluateFeasibility(move(goal, true)).reasonCode());
    }

    @Test
    void noSustainedAttackOrStaleSessionCanStart() {
        ActionRequest hold = MotorTestHarness.leaseRequest("hold", task, ActionKind.CONTINUOUS_INTERACT,
            MotorTestHarness.target(session, chest, "chest"), Collections.emptyMap());
        assertEquals(UNVERIFIED_PROTOCOL_PATH, motor.evaluateFeasibility(hold).reasonCode());
        assertEquals(BLOCKED, motor.startOrContinueLease(MotorTestHarness.leaseFrom("hold", hold, 10, clock)).state());
        ControlLease stale = MotorTestHarness.leaseFrom("old", move(goal, true), 10, clock);
        motor.onSessionStarted(new SessionId("new"), new DimensionId(0), clock.epochMillis());
        assertEquals(SESSION_STALE, motor.startOrContinueLease(stale).reasonCode());
        tick();
        assertTrue(player.activeInputs.isEmpty());
    }

    @Test
    void pendingWindowAndUnknownCursorBlockMovement() {
        world.withChest(chest, MotorWorldTopology.ChestKind.NORMAL_CHEST);
        ActionRequest open = open(Collections.singletonMap(EXPECTED_CONTAINER_TYPE, "ContainerChest"));
        assertEquals(ActionOutcomeState.PENDING, motor.executeAtomic(MotorTestHarness.permitFrom(open, clock)).state());
        ActionRequest move = move(goal, true);
        assertFalse(motor.evaluateFeasibility(move).feasible());
        assertEquals(BLOCKED, motor.startOrContinueLease(MotorTestHarness.leaseFrom("other", move, 20, clock)).state());
        motor.releaseAllSimulatedInputs(EMERGENCY_STOPPED);
        player.cursorSlot = SlotSnapshot.unknown(0);
        assertFalse(motor.evaluateFeasibility(move).feasible());
        assertTrue(player.activeInputs.isEmpty());
    }

    @Test
    void manualMovementYieldsOnlySimulatedKeysAndKeepsTheLease() {
        start();
        tick();
        player.manualInputActive = true;
        tick();
        assertTrue(player.activeInputs.isEmpty());
        assertTrue(player.manualInputActive);
        assertTrue(listener.leaseReports.isEmpty());
        player.manualInputActive = false;
        tick();
        assertTrue(player.activeInputs.containsKey(MotorPlayerController.SimulatedInput.MOVE_FORWARD));
        motor.yieldForPlayerInput();
        assertTrue(player.activeInputs.isEmpty());
        tick();
        assertTrue(player.activeInputs.isEmpty());
        tick();
        assertTrue(player.activeInputs.containsKey(MotorPlayerController.SimulatedInput.MOVE_FORWARD));
        assertTrue(listener.leaseReports.isEmpty());
    }

    @Test
    void playerInventoryYieldsMovementButDoesNotEndTheTask() {
        start();
        tick();
        assertTrue(player.activeInputs.containsKey(MotorPlayerController.SimulatedInput.MOVE_FORWARD));
        assertEquals(ContainerHookDecision.PASS_THROUGH, motor.onWindowOpen(
            new ContainerWindowEvent(0, "ContainerPlayer", null, clock.monotonicNanos())));
        assertTrue(player.activeInputs.isEmpty());
        player.manualInputActive = true;
        player.cursorSlot = SlotSnapshot.occupied(0, new ItemKey("test:item", 0), 2);
        tick();
        assertTrue(player.activeInputs.isEmpty());
        assertTrue(listener.leaseReports.isEmpty());
        player.cursorSlot = SlotSnapshot.empty(0);
        player.manualInputActive = false;
        tick();
        assertTrue(player.activeInputs.containsKey(MotorPlayerController.SimulatedInput.MOVE_FORWARD));
        assertTrue(listener.leaseReports.isEmpty());
    }

    @Test
    void allFacesAndHighAltitudeAreMeasured() {
        BlockPos3 high = new BlockPos3(0, 75, 2);
        world.withSolid(high);
        MotorPrecheckResult result = motor.evaluateFeasibility(move(high, false));
        assertEquals(NAV_HIGH_ALTITUDE, result.reasonCode());
        assertEquals("11", result.measuredValues().get("heightDelta"));
        for (BlockFace face : BlockFace.values()) world.withSolid(chest.offset(face));
        result = motor.evaluateFeasibility(move(chest, false));
        assertEquals(NAV_ALL_FACES_BLOCKED, result.reasonCode());
        for (BlockFace face : BlockFace.values()) {
            assertEquals("BLOCKED", result.measuredValues().get("face." + face.name()));
        }
    }

    @Test
    void trappedChestNeverPairsWithNormalAndBothLidsAreChecked() {
        BlockPos3 adjacent = chest.offset(BlockFace.SOUTH);
        world.withChest(chest, MotorWorldTopology.ChestKind.NORMAL_CHEST)
            .withChest(adjacent, MotorWorldTopology.ChestKind.TRAPPED_CHEST)
            .withSolid(adjacent.offset(BlockFace.UP));
        assertFalse(motor.reachabilityAnalyzer().inspectChestGeometry(world, chest).isDoubleChest());
        world.withChest(adjacent, MotorWorldTopology.ChestKind.NORMAL_CHEST);
        assertFalse(motor.reachabilityAnalyzer().inspectChestGeometry(world, chest).isLidClear());
        assertEquals(NAV_CHEST_LID_BLOCKED, motor.evaluateFeasibility(
            open(Collections.singletonMap(EXPECTED_CONTAINER_TYPE, "ContainerChest"))).reasonCode());
    }

    @Test
    void callerCannotIncreaseReachOrForceAnInvalidFace() {
        player.reachDistance = 1.0;
        world.withChest(chest, MotorWorldTopology.ChestKind.NORMAL_CHEST);
        Map<String, String> params = new java.util.LinkedHashMap<>();
        params.put(EXPECTED_CONTAINER_TYPE, "ContainerChest");
        params.put(MAX_REACH, "99999");
        assertFalse(motor.evaluateFeasibility(open(params)).feasible());
        assertFalse(motor.reachabilityAnalyzer().planNavigationToTarget(world, player.feet, player.playerEyePosition(),
            chest, null, 1.0, false, false, true, Collections.emptyMap()).reachableNow());
        params.put(MAX_REACH, "NaN");
        assertFalse(motor.evaluateFeasibility(open(params)).feasible());
        params.remove(MAX_REACH);
        params.put(INTERACT_FACE, "invalid");
        assertEquals(INVALID_PARAMETERS, motor.evaluateFeasibility(open(params)).reasonCode());
    }

    @Test
    void arbitraryContainerPackageCannotMasqueradeAsStandardChest() {
        assertTrue(FourFactorWindowVerifier.matchesContainerType("ContainerChest", "net.minecraft.inventory.ContainerChest"));
        world.withChest(chest, MotorWorldTopology.ChestKind.NORMAL_CHEST);
        ActionRequest open = open(Collections.singletonMap(EXPECTED_CONTAINER_TYPE, "ContainerChest"));
        assertEquals(ActionOutcomeState.PENDING, motor.executeAtomic(MotorTestHarness.permitFrom(open, clock)).state());
        player.openWindowId = 1;
        player.openContainerType = "other.ContainerChest";
        assertEquals(ContainerHookDecision.PASS_THROUGH, motor.onWindowOpen(
            new ContainerWindowEvent(1, player.openContainerType, chest, clock.monotonicNanos())));
        assertFalse(motor.activeContainerSession().isPresent());
        assertEquals(0, player.windowClickCount);
    }

    @Test
    void topologyExceptionCannotLeaveSimulatedMovementActive() {
        start();
        tick();
        player.failNextCapture = new IllegalStateException("broken geometry");
        tick();
        assertEquals(BLOCKED, listener.leaseReports.get(0).state());
        assertTrue(player.activeInputs.isEmpty());
    }
}
