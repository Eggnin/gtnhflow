package com.gtnhflow.platform.motor;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.motor.ControlLeaseReport;
import com.gtnhflow.api.internal.motor.ControlLeaseState;
import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.internal.motor.MotorPrecheckResult;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

/**
 * M01 acceptance tests: end-to-end vanilla single-chest withdraw of 1 item into an empty player
 * inventory slot, confirming via {@code S32PacketConfirmTransaction(true)} without waiting for a
 * redundant {@code S2F/S30} resend, and closing cleanly.
 */
final class MotorM01VanillaChestWithdrawTest {

    private static final ItemKey IRON_INGOT = new ItemKey("minecraft:iron_ingot", 0);

    @Test
    void vanillaSingleChestWithdrawOneItemS32FastConfirmAndClose() {
        MotorTestHarness.FakeMotorClock clock = new MotorTestHarness.FakeMotorClock();
        BlockPos3 chestPos = new BlockPos3(6, 64, 0);
        MotorTestHarness.GridWorldTopology topo = new MotorTestHarness.GridWorldTopology()
            .withFlatFloor(63, -2, 10, -4, 4)
            .withChest(chestPos, MotorWorldTopology.ChestKind.NORMAL_CHEST);

        MotorTestHarness.FakeMotorPlayerController player = new MotorTestHarness.FakeMotorPlayerController(topo);
        player.moveTo(new BlockPos3(0, 64, 0));

        MotorTestHarness.FakePermitIssuer permitIssuer = new MotorTestHarness.FakePermitIssuer();
        MotorTestHarness.RecordingDiagnosticsSink diag = new MotorTestHarness.RecordingDiagnosticsSink();
        MotorTestHarness.RecordingMotorReportListener reports = new MotorTestHarness.RecordingMotorReportListener();

        PlatformMotorService motor = new PlatformMotorService(
            clock,
            player,
            diag,
            permitIssuer::renewLease,
            MotorTestHarness.availableTestAdapters());
        motor.setReportListener(reports);
        SessionId sessionId = new SessionId("sess-m01");
        motor.onSessionStarted(sessionId, new DimensionId(0), clock.epochMillis());

        TaskId taskId = new TaskId("task-m01");
        TargetRef chestRef = MotorTestHarness.target(sessionId, chestPos, "chest:6,64,0");

        // 1. Navigate to an unobstructed eye-line vantage under a short-period ControlLease
        ActionRequest moveReq = MotorTestHarness.leaseRequest(
            "act-move",
            taskId,
            ActionKind.MOVE_TO_TARGET,
            chestRef,
            Collections.singletonMap(MotorParameterKeys.REQUIRE_OPEN_LID, "true"));
        Assertions.assertTrue(motor.evaluateFeasibility(moveReq).feasible());

        ControlLease moveLease = MotorTestHarness.leaseFrom("lease-m01", moveReq, 20, clock);
        ControlLeaseReport startReport = motor.startOrContinueLease(moveLease);
        Assertions.assertEquals(ControlLeaseState.ACTIVE, startReport.state());

        for (int t = 0; t < 40 && reports.leaseReports.isEmpty(); t++) {
            clock.advanceTicks(1);
            motor.onClientTick(clock.monotonicNanos());
            player.simulateOneWalkTickToward(0.25D);
        }
        Assertions.assertEquals(1, reports.leaseReports.size());
        Assertions.assertEquals(ControlLeaseState.COMPLETED, reports.leaseReports.get(0).state());
        Assertions.assertTrue(player.activeInputs.isEmpty(), "Simulated inputs must be released on arrival");

        // 2. Open vanilla chest (G06 -> executeAtomic -> 4-factor onWindowOpen -> baseline sync)
        Map<String, String> openParams = new LinkedHashMap<String, String>();
        openParams.put(MotorParameterKeys.EXPECTED_CONTAINER_TYPE, "net.minecraft.inventory.ContainerChest");
        openParams.put(MotorParameterKeys.REQUIRE_OPEN_LID, "true");
        ActionRequest openReq = MotorTestHarness.atomicRequest(
            "act-open",
            taskId,
            ActionKind.OPEN_CONTAINER,
            chestRef,
            null,
            openParams);
        MotorPrecheckResult openPrecheck = motor.evaluateFeasibility(openReq);
        Assertions.assertTrue(openPrecheck.feasible(), openPrecheck.message());

        ActionPermit openPermit = MotorTestHarness.permitFrom(openReq, clock);
        MotorExecutionReport openImmediate = motor.executeAtomic(openPermit);
        Assertions.assertEquals(ActionOutcomeState.PENDING, openImmediate.state());
        Assertions.assertEquals(1, player.openRightClickCount);

        // Server opens ContainerChest with windowId=3 at chestPos
        player.openWindowId = 3;
        player.openContainerType = "net.minecraft.inventory.ContainerChest";
        ContainerHookDecision hookDecision = motor.onWindowOpen(new ContainerWindowEvent(
            3,
            "net.minecraft.inventory.ContainerChest",
            chestPos,
            clock.monotonicNanos()));
        Assertions.assertEquals(ContainerHookDecision.SUPPRESS_GUI_OPEN, hookDecision);
        Assertions.assertTrue(motor.activeContainerSession().isPresent());
        ContainerSessionId boundSession = motor.activeContainerSession().get();
        Assertions.assertEquals(3, boundSession.windowId());

        // Server delivers initial baseline slots (slot 0 has 1x iron_ingot, player inventory empty, cursor empty)
        List<SlotSnapshot> chestBefore = Arrays.asList(
            SlotSnapshot.occupied(0, IRON_INGOT, 1L),
            SlotSnapshot.empty(1));
        List<SlotSnapshot> invBefore = MotorTestHarness.emptyPlayerInventory(36);
        player.containerSlots = chestBefore;
        player.playerInventorySlots = invBefore;
        player.cursorSlot = SlotSnapshot.empty(0);
        motor.onWindowItemsSynced(3, chestBefore, invBefore, SlotSnapshot.empty(0), clock.monotonicNanos());

        Assertions.assertEquals(1, reports.atomicReports.size());
        Assertions.assertEquals(ActionOutcomeState.CONFIRMED, reports.atomicReports.get(0).state());
        Assertions.assertEquals(boundSession, reports.atomicReports.get(0).containerSessionId().get());

        // 3. Single shift-withdraw click verified via S32(accepted=true) without redundant S2F resend
        Map<String, String> clickParams = new LinkedHashMap<String, String>();
        clickParams.put(MotorParameterKeys.PROTOCOL_TYPE, "VANILLA_CONTAINER_S32");
        clickParams.put(MotorParameterKeys.OPERATION_DIRECTION, MotorParameterKeys.DIR_WITHDRAW);
        clickParams.put(MotorParameterKeys.SOURCE_SLOT, "0");
        clickParams.put(MotorParameterKeys.CLICK_BUTTON, "0");
        clickParams.put(MotorParameterKeys.CLICK_MODE, "1");
        clickParams.put(MotorParameterKeys.EXPECTED_ITEM_REGISTRY, "minecraft:iron_ingot");
        clickParams.put(MotorParameterKeys.EXPECTED_ITEM_META, "0");
        clickParams.put(MotorParameterKeys.EXPECTED_DELTA_UNITS, "1");
        ActionRequest clickReq = MotorTestHarness.atomicRequest(
            "act-click",
            taskId,
            ActionKind.CONTAINER_CLICK,
            chestRef,
            boundSession,
            clickParams);
        Assertions.assertTrue(motor.evaluateFeasibility(clickReq).feasible());

        int releasesBeforeClick = player.releaseInputsCallCount;
        SlotSnapshot carriedBefore = player.cursorSlot;
        MotorExecutionReport clickImmediate = motor.executeAtomic(MotorTestHarness.permitFrom(clickReq, clock));
        Assertions.assertEquals(ActionOutcomeState.PENDING, clickImmediate.state());
        Assertions.assertEquals(1, player.windowClickCount);
        Assertions.assertEquals(1, player.lastClickMode);
        Assertions.assertEquals(0, player.lastWindowSlot);
        Assertions.assertTrue(player.activeInputs.isEmpty());
        Assertions.assertSame(carriedBefore, player.cursorSlot);
        Assertions.assertEquals(SlotSnapshot.empty(0), player.cursorSlot);
        Assertions.assertEquals(37, clickImmediate.affectedResources().size());
        Assertions.assertFalse(clickImmediate.affectedResources().contains(MotorTestHarness.CURSOR));
        for (int i = 0; i < 36; i++) {
            Assertions.assertTrue(clickImmediate.affectedResources().contains(MotorTestHarness.playerSlot(i)));
        }

        // Client container reflects local predicted result: chest slot 0 empty, player slot 0 has 1x iron_ingot, cursor empty
        List<SlotSnapshot> chestAfter = Arrays.asList(SlotSnapshot.empty(0), SlotSnapshot.empty(1));
        List<SlotSnapshot> invAfter = MotorTestHarness.emptyPlayerInventory(36);
        invAfter.set(0, SlotSnapshot.occupied(0, IRON_INGOT, 1L));
        player.containerSlots = chestAfter;
        player.playerInventorySlots = invAfter;
        player.cursorSlot = SlotSnapshot.empty(0);

        // Server sends S32PacketConfirmTransaction(windowId=3, actionNumber=1, accepted=true) — NO S2F/S30 resend!
        motor.onTransactionConfirmed(3, (short) 1, true, clock.monotonicNanos());
        // Duplicate S32(true) must be ignored (settled strictly once)
        motor.onTransactionConfirmed(3, (short) 1, true, clock.monotonicNanos());

        Assertions.assertEquals(2, reports.atomicReports.size());
        MotorExecutionReport clickSettled = reports.atomicReports.get(1);
        Assertions.assertEquals(ActionOutcomeState.CONFIRMED, clickSettled.state());
        Assertions.assertEquals(1L, clickSettled.verifiedUnits());
        Assertions.assertEquals(MotorReasonCodes.S32_CONFIRMED, clickSettled.reasonCode());
        Assertions.assertEquals(2, clickSettled.affectedResources().size());
        Assertions.assertTrue(clickSettled.affectedResources().contains(chestRef.resourceKey()));
        Assertions.assertTrue(clickSettled.affectedResources().contains(MotorTestHarness.playerSlot(0)));
        Assertions.assertFalse(clickSettled.unrelatedMutationObserved());
        Assertions.assertEquals(1, player.windowClickCount);
        Assertions.assertEquals(releasesBeforeClick, player.releaseInputsCallCount);
        Assertions.assertTrue(player.activeInputs.isEmpty());
        Assertions.assertEquals(SlotSnapshot.empty(0), player.cursorSlot);

        // 4. Close container cleanly via G06 -> executeAtomic
        ActionRequest closeReq = MotorTestHarness.atomicRequest(
            "act-close",
            taskId,
            ActionKind.CLOSE_CONTAINER,
            chestRef,
            boundSession,
            Collections.<String, String>emptyMap());
        Assertions.assertTrue(motor.evaluateFeasibility(closeReq).feasible());

        MotorExecutionReport closeReport = motor.executeAtomic(MotorTestHarness.permitFrom(closeReq, clock));
        Assertions.assertEquals(ActionOutcomeState.CONFIRMED, closeReport.state());
        Assertions.assertEquals(1, player.closeWindowCount);
        Assertions.assertFalse(motor.activeContainerSession().isPresent(), "Closing must invalidate ContainerSessionId");
    }

    @Test
    void vanillaTwoStepPickupToCursorThenPlaceIntoInventory() {
        MotorTestHarness.FakeMotorClock clock = new MotorTestHarness.FakeMotorClock();
        BlockPos3 chestPos = new BlockPos3(2, 64, 0);
        MotorTestHarness.GridWorldTopology topo = new MotorTestHarness.GridWorldTopology()
            .withFlatFloor(63, -2, 6, -4, 4)
            .withChest(chestPos, MotorWorldTopology.ChestKind.NORMAL_CHEST);
        MotorTestHarness.FakeMotorPlayerController player = new MotorTestHarness.FakeMotorPlayerController(topo);
        player.moveTo(new BlockPos3(0, 64, 0));

        MotorTestHarness.RecordingMotorReportListener reports = new MotorTestHarness.RecordingMotorReportListener();
        PlatformMotorService motor = new PlatformMotorService(
            clock,
            player,
            new MotorTestHarness.RecordingDiagnosticsSink(),
            new MotorTestHarness.FakePermitIssuer()::renewLease,
            MotorTestHarness.availableTestAdapters());
        motor.setReportListener(reports);

        SessionId sessionId = new SessionId("sess-m01-2step");
        TaskId taskId = new TaskId("task-m01-2step");
        TargetRef chestRef = MotorTestHarness.target(sessionId, chestPos, "chest:2,64,0");
        motor.onSessionStarted(sessionId, new DimensionId(0), clock.epochMillis());

        // Open & bind window
        ActionRequest openReq = MotorTestHarness.atomicRequest(
            "open-1", taskId, ActionKind.OPEN_CONTAINER, chestRef, null,
            Collections.singletonMap(MotorParameterKeys.EXPECTED_CONTAINER_TYPE, "ContainerChest"));
        motor.executeAtomic(MotorTestHarness.permitFrom(openReq, clock));
        player.openWindowId = 4;
        player.openContainerType = "ContainerChest";
        Assertions.assertEquals(
            ContainerHookDecision.SUPPRESS_GUI_OPEN,
            motor.onWindowOpen(new ContainerWindowEvent(4, "ContainerChest", chestPos, clock.monotonicNanos())));
        ContainerSessionId bound = motor.activeContainerSession().get();

        List<SlotSnapshot> chestInitial = Collections.singletonList(SlotSnapshot.occupied(0, IRON_INGOT, 1L));
        List<SlotSnapshot> invInitial = MotorTestHarness.emptyPlayerInventory(36);
        player.containerSlots = chestInitial;
        player.playerInventorySlots = invInitial;
        player.cursorSlot = SlotSnapshot.empty(0);
        motor.onWindowItemsSynced(4, chestInitial, invInitial, SlotSnapshot.empty(0), clock.monotonicNanos());

        // Step A: Pickup 1x iron_ingot onto cursor
        Map<String, String> pickupParams = new LinkedHashMap<String, String>();
        pickupParams.put(MotorParameterKeys.OPERATION_DIRECTION, MotorParameterKeys.DIR_PICKUP_TO_CURSOR);
        pickupParams.put(MotorParameterKeys.SOURCE_SLOT, "0");
        pickupParams.put(MotorParameterKeys.CLICK_MODE, "0");
        pickupParams.put(MotorParameterKeys.EXPECTED_ITEM_REGISTRY, "minecraft:iron_ingot");
        pickupParams.put(MotorParameterKeys.EXPECTED_DELTA_UNITS, "1");
        ActionRequest pickupReq = MotorTestHarness.atomicRequest(
            "pickup-1", taskId, ActionKind.CONTAINER_CLICK, chestRef, bound, pickupParams);
        Assertions.assertTrue(motor.evaluateFeasibility(pickupReq).feasible());
        motor.executeAtomic(MotorTestHarness.permitFrom(pickupReq, clock));

        player.containerSlots = Collections.singletonList(SlotSnapshot.empty(0));
        player.cursorSlot = SlotSnapshot.occupied(0, IRON_INGOT, 1L);
        motor.onTransactionConfirmed(4, (short) 1, true, clock.monotonicNanos());
        Assertions.assertEquals(ActionOutcomeState.CONFIRMED, reports.atomicReports.get(1).state());
        Assertions.assertEquals(1L, reports.atomicReports.get(1).verifiedUnits());

        // Step B: Place from cursor into player inventory slot 0
        Map<String, String> placeParams = new LinkedHashMap<String, String>();
        placeParams.put(MotorParameterKeys.OPERATION_DIRECTION, MotorParameterKeys.DIR_PLACE_FROM_CURSOR);
        placeParams.put(MotorParameterKeys.TARGET_SLOT, "0");
        placeParams.put(MotorParameterKeys.CLICK_MODE, "0");
        placeParams.put(MotorParameterKeys.EXPECTED_ITEM_REGISTRY, "minecraft:iron_ingot");
        placeParams.put(MotorParameterKeys.EXPECTED_DELTA_UNITS, "1");
        ActionRequest placeReq = MotorTestHarness.atomicRequest(
            "place-1", taskId, ActionKind.CONTAINER_CLICK, chestRef, bound, placeParams);
        player.playerSlotMappingAvailable = false;
        Assertions.assertEquals(MotorReasonCodes.INVALID_PARAMETERS, motor.evaluateFeasibility(placeReq).reasonCode());
        Assertions.assertEquals(1, player.windowClickCount);
        player.playerSlotMappingAvailable = true;
        Assertions.assertTrue(motor.evaluateFeasibility(placeReq).feasible());
        motor.executeAtomic(MotorTestHarness.permitFrom(placeReq, clock));

        List<SlotSnapshot> invFinal = MotorTestHarness.emptyPlayerInventory(36);
        invFinal.set(0, SlotSnapshot.occupied(0, IRON_INGOT, 1L));
        player.playerInventorySlots = invFinal;
        player.cursorSlot = SlotSnapshot.empty(0);
        motor.onTransactionConfirmed(4, (short) 2, true, clock.monotonicNanos());
        Assertions.assertEquals(ActionOutcomeState.CONFIRMED, reports.atomicReports.get(2).state());
        Assertions.assertEquals(1L, reports.atomicReports.get(2).verifiedUnits());
    }
}
