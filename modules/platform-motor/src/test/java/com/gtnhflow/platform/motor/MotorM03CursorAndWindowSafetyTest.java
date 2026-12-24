package com.gtnhflow.platform.motor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.motor.MotorPrecheckResult;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

/**
 * M03 acceptance tests: pickup onto cursor followed by emergency stop, player takeover, and
 * player opening a new window that reuses the same server {@code windowId}.
 */
final class MotorM03CursorAndWindowSafetyTest {

    private static final ItemKey DIAMOND = new ItemKey("minecraft:diamond", 0);

    @Test
    void offThreadControlNeverReadsPlayerStateOrClearsPendingBindings() throws Exception {
        OpenFixture f = new OpenFixture();
        int releases = f.player.releaseInputsCallCount;
        FutureTask<Void> worker = new FutureTask<>(() -> {
            Assertions.assertThrows(IllegalStateException.class,
                () -> f.motor.executeAtomic(MotorTestHarness.permitFrom(f.open, f.clock)));
            Assertions.assertThrows(IllegalStateException.class,
                () -> f.motor.revokeTask(f.open.targetRef().sessionId(), f.open.taskId(), f.open.generation(), "cancel"));
            Assertions.assertThrows(IllegalStateException.class, () -> f.motor.releaseAllSimulatedInputs("stop"));
            return null;
        });
        new Thread(worker, "motor-test").start();
        worker.get();
        Assertions.assertEquals(releases, f.player.releaseInputsCallCount);
        Assertions.assertEquals(0, f.player.openRightClickCount);
        Assertions.assertEquals(ActionOutcomeState.PENDING,
            f.motor.executeAtomic(MotorTestHarness.permitFrom(f.open, f.clock)).state());
    }

    @Test
    void pendingOpenRevocationIsScopedAndLateWindowNeverBinds() {
        OpenFixture f = new OpenFixture();
        SessionId session = f.open.targetRef().sessionId();
        TaskId task = f.open.taskId();
        int releases = f.player.releaseInputsCallCount;
        Assertions.assertEquals(ActionOutcomeState.PENDING,
            f.motor.executeAtomic(MotorTestHarness.permitFrom(f.open, f.clock)).state());
        f.motor.revokeTask(new SessionId("old"), task, f.open.generation(), "old session");
        f.motor.revokeTask(session, new TaskId("other"), f.open.generation(), "other");
        f.motor.revokeTask(session, task, TaskGeneration.INITIAL.next(), "wrong generation");
        Assertions.assertTrue(f.reports.atomicReports.isEmpty());
        f.motor.revokeTask(session, task, f.open.generation(), "cancel");
        f.motor.revokeTask(session, task, f.open.generation(), "duplicate");
        Assertions.assertEquals(1, f.reports.atomicReports.size());
        Assertions.assertEquals(ActionOutcomeState.UNKNOWN, f.reports.atomicReports.get(0).state());
        Assertions.assertEquals(f.open.actionId(), f.reports.atomicReports.get(0).actionId());
        Assertions.assertEquals(releases, f.player.releaseInputsCallCount);
        f.assertWindowRemainsWithPlayer();
    }

    @Test
    void releaseFailureCannotBindALateWindowAfterCancellation() {
        OpenFixture f = new OpenFixture();
        Assertions.assertEquals(ActionOutcomeState.PENDING,
            f.motor.executeAtomic(MotorTestHarness.permitFrom(f.open, f.clock)).state());
        f.player.releaseFailure = new IllegalStateException("input unavailable");
        Assertions.assertThrows(IllegalStateException.class, () -> f.motor.releaseAllSimulatedInputs("CANCELLED"));
        f.assertWindowRemainsWithPlayer();
        Assertions.assertEquals(1, f.player.openRightClickCount);
        Assertions.assertEquals(1, f.reports.atomicReports.size());
        Assertions.assertEquals(ActionOutcomeState.UNKNOWN, f.reports.atomicReports.get(0).state());
    }

    @Test
    void failedSnapshotBeforeSendingDoesNotArmWindowBinding() {
        OpenFixture f = new OpenFixture();
        f.player.failInventoryReadAt = 2; // G07 precheck succeeds, then the send-time snapshot fails.
        Assertions.assertEquals(ActionOutcomeState.NOT_SENT,
            f.motor.executeAtomic(MotorTestHarness.permitFrom(f.open, f.clock)).state());
        f.assertWindowRemainsWithPlayer();
        Assertions.assertEquals(0, f.player.openRightClickCount);
        Assertions.assertTrue(f.reports.atomicReports.isEmpty());
    }

    private static final class OpenFixture {
        final MotorTestHarness.FakeMotorClock clock = new MotorTestHarness.FakeMotorClock();
        final BlockPos3 chest = new BlockPos3(2, 64, 0);
        final MotorTestHarness.FakeMotorPlayerController player = new MotorTestHarness.FakeMotorPlayerController(
            new MotorTestHarness.GridWorldTopology().withFlatFloor(63, -2, 6, -4, 4)
                .withChest(chest, MotorWorldTopology.ChestKind.NORMAL_CHEST));
        final MotorTestHarness.RecordingMotorReportListener reports = new MotorTestHarness.RecordingMotorReportListener();
        final PlatformMotorService motor = new PlatformMotorService(clock, player,
            new MotorTestHarness.RecordingDiagnosticsSink(), new MotorTestHarness.FakePermitIssuer()::renewLease,
            MotorTestHarness.availableTestAdapters());
        final ActionRequest open;

        OpenFixture() {
            SessionId session = new SessionId("sess-late");
            motor.setReportListener(reports);
            motor.onSessionStarted(session, new DimensionId(0), clock.epochMillis());
            open = MotorTestHarness.atomicRequest("open", new TaskId("task-late"), ActionKind.OPEN_CONTAINER,
                MotorTestHarness.target(session, chest, "chest:2,64,0"), null,
                Collections.singletonMap(MotorParameterKeys.EXPECTED_CONTAINER_TYPE, "ContainerChest"));
            Assertions.assertTrue(motor.evaluateFeasibility(open).feasible());
        }

        void assertWindowRemainsWithPlayer() {
            player.openWindowId = 7;
            player.openContainerType = "ContainerChest";
            Assertions.assertEquals(ContainerHookDecision.PASS_THROUGH,
                motor.onWindowOpen(new ContainerWindowEvent(7, "ContainerChest", chest, clock.monotonicNanos())));
            motor.onWindowItemsSynced(7, Collections.singletonList(SlotSnapshot.occupied(0, DIAMOND, 1)),
                player.playerInventorySlots, player.cursorSlot, clock.monotonicNanos());
            Assertions.assertFalse(motor.activeContainerSession().isPresent());
            Assertions.assertEquals(0, player.windowClickCount);
            Assertions.assertEquals(0, player.closeWindowCount);
        }
    }

    @Test
    void emergencyStopWithItemOnCursorPreservesCursorAndSendsZeroFollowupPackets() {
        MotorTestHarness.FakeMotorClock clock = new MotorTestHarness.FakeMotorClock();
        BlockPos3 chestPos = new BlockPos3(2, 64, 0);
        MotorTestHarness.GridWorldTopology topo = new MotorTestHarness.GridWorldTopology()
            .withFlatFloor(63, -2, 6, -4, 4)
            .withChest(chestPos, MotorWorldTopology.ChestKind.NORMAL_CHEST);
        MotorTestHarness.FakeMotorPlayerController player = new MotorTestHarness.FakeMotorPlayerController(topo);
        MotorTestHarness.RecordingMotorReportListener reports = new MotorTestHarness.RecordingMotorReportListener();

        PlatformMotorService motor = new PlatformMotorService(
            clock,
            player,
            new MotorTestHarness.RecordingDiagnosticsSink(),
            new MotorTestHarness.FakePermitIssuer()::renewLease,
            MotorTestHarness.availableTestAdapters());
        motor.setReportListener(reports);

        SessionId sessionId = new SessionId("sess-m03");
        TaskId taskId = new TaskId("task-m03");
        TargetRef chestRef = MotorTestHarness.target(sessionId, chestPos, "chest:2,64,0");
        motor.onSessionStarted(sessionId, new DimensionId(0), clock.epochMillis());

        // Bind container windowId=7
        motor.executeAtomic(MotorTestHarness.permitFrom(
            MotorTestHarness.atomicRequest("open", taskId, ActionKind.OPEN_CONTAINER, chestRef, null,
                Collections.singletonMap(MotorParameterKeys.EXPECTED_CONTAINER_TYPE, "ContainerChest")),
            clock));
        player.openWindowId = 7;
        player.openContainerType = "ContainerChest";
        motor.onWindowOpen(new ContainerWindowEvent(7, "ContainerChest", chestPos, clock.monotonicNanos()));
        ContainerSessionId bound = motor.activeContainerSession().get();

        List<SlotSnapshot> chestBefore = Collections.singletonList(SlotSnapshot.occupied(0, DIAMOND, 1L));
        player.containerSlots = chestBefore;
        player.playerInventorySlots = MotorTestHarness.emptyPlayerInventory(36);
        motor.onWindowItemsSynced(7, chestBefore, player.playerInventorySlots, SlotSnapshot.empty(0), clock.monotonicNanos());

        // Pick up 1x diamond onto cursor
        Map<String, String> pickupParams = new LinkedHashMap<String, String>();
        pickupParams.put(MotorParameterKeys.OPERATION_DIRECTION, MotorParameterKeys.DIR_PICKUP_TO_CURSOR);
        pickupParams.put(MotorParameterKeys.SOURCE_SLOT, "0");
        pickupParams.put(MotorParameterKeys.CLICK_MODE, "0");
        pickupParams.put(MotorParameterKeys.EXPECTED_ITEM_REGISTRY, "minecraft:diamond");
        pickupParams.put(MotorParameterKeys.EXPECTED_DELTA_UNITS, "1");
        ActionRequest pickupReq = MotorTestHarness.atomicRequest(
            "pickup", taskId, ActionKind.CONTAINER_CLICK, chestRef, bound, pickupParams);
        motor.executeAtomic(MotorTestHarness.permitFrom(pickupReq, clock));

        player.containerSlots = Collections.singletonList(SlotSnapshot.empty(0));
        player.cursorSlot = SlotSnapshot.occupied(0, DIAMOND, 1L);
        motor.onTransactionConfirmed(7, (short) 1, true, clock.monotonicNanos());
        Assertions.assertEquals(ActionOutcomeState.CONFIRMED, reports.atomicReports.get(1).state());

        int clicksBeforeStop = player.windowClickCount;
        int closesBeforeStop = player.closeWindowCount;

        // Trigger emergency stop while diamond is held on cursor!
        motor.releaseAllSimulatedInputs(MotorReasonCodes.EMERGENCY_STOPPED);

        // Must preserve cursor item, zero reverse clicks, zero close window packets!
        Assertions.assertEquals(SlotSnapshot.occupied(0, DIAMOND, 1L), player.readCursorSlot());
        Assertions.assertEquals(clicksBeforeStop, player.windowClickCount, "Must not reverse-click or drop cursor item");
        Assertions.assertEquals(closesBeforeStop, player.closeWindowCount, "Must not close window on emergency stop");
        Assertions.assertTrue(player.activeInputs.isEmpty());
        Assertions.assertFalse(motor.activeContainerSession().isPresent(), "Motor relinquishes ownership on stop");

        // Attempting to open another container while cursor holds item must be rejected
        ActionRequest otherOpen = MotorTestHarness.atomicRequest(
            "open-other", taskId, ActionKind.OPEN_CONTAINER, chestRef, null, Collections.<String, String>emptyMap());
        MotorPrecheckResult otherOpenCheck = motor.evaluateFeasibility(otherOpen);
        Assertions.assertFalse(otherOpenCheck.feasible());
        Assertions.assertEquals(MotorReasonCodes.CURSOR_OCCUPIED, otherOpenCheck.reasonCode());
    }

    @Test
    void playerOpeningNewWindowReusingSameWindowIdDefeatsBindingAndNeverClosesPlayerWindow() {
        MotorTestHarness.FakeMotorClock clock = new MotorTestHarness.FakeMotorClock();
        BlockPos3 chestPos = new BlockPos3(2, 64, 0);
        BlockPos3 playerChestPos = new BlockPos3(0, 64, 2);
        MotorTestHarness.GridWorldTopology topo = new MotorTestHarness.GridWorldTopology()
            .withFlatFloor(63, -2, 6, -4, 4)
            .withChest(chestPos, MotorWorldTopology.ChestKind.NORMAL_CHEST)
            .withChest(playerChestPos, MotorWorldTopology.ChestKind.NORMAL_CHEST);
        MotorTestHarness.FakeMotorPlayerController player = new MotorTestHarness.FakeMotorPlayerController(topo);

        PlatformMotorService motor = new PlatformMotorService(
            clock,
            player,
            new MotorTestHarness.RecordingDiagnosticsSink(),
            new MotorTestHarness.FakePermitIssuer()::renewLease,
            MotorTestHarness.availableTestAdapters());
        SessionId sessionId = new SessionId("sess-m03-reuse");
        TaskId taskId = new TaskId("task-m03-reuse");
        TargetRef chestRef = MotorTestHarness.target(sessionId, chestPos, "chest:2,64,0");
        motor.onSessionStarted(sessionId, new DimensionId(0), clock.epochMillis());

        // Motor opens chestPos and binds windowId=7
        motor.executeAtomic(MotorTestHarness.permitFrom(
            MotorTestHarness.atomicRequest("open-1", taskId, ActionKind.OPEN_CONTAINER, chestRef, null,
                Collections.singletonMap(MotorParameterKeys.EXPECTED_CONTAINER_TYPE, "ContainerChest")),
            clock));
        player.openWindowId = 7;
        player.openContainerType = "ContainerChest";
        Assertions.assertEquals(
            ContainerHookDecision.SUPPRESS_GUI_OPEN,
            motor.onWindowOpen(new ContainerWindowEvent(7, "ContainerChest", chestPos, clock.monotonicNanos())));
        ContainerSessionId oldBound = motor.activeContainerSession().get();
        motor.onWindowItemsSynced(7, Collections.singletonList(SlotSnapshot.occupied(0, DIAMOND, 1L)),
            player.playerInventorySlots, SlotSnapshot.empty(0), clock.monotonicNanos());

        // Player manually opens another chest AND server reuses windowId=7!
        ContainerHookDecision playerDecision = motor.onWindowOpen(
            new ContainerWindowEvent(7, "ContainerChest", playerChestPos, clock.monotonicNanos()));
        Assertions.assertEquals(
            ContainerHookDecision.PASS_THROUGH,
            playerDecision,
            "Player's window must pass through without suppression");
        Assertions.assertFalse(
            motor.activeContainerSession().isPresent(),
            "Old motor binding must be immediately invalidated on windowId reuse");

        // Any click or close referencing oldBound MUST be rejected and send ZERO packets
        ActionRequest staleClick = MotorTestHarness.atomicRequest(
            "stale-click", taskId, ActionKind.CONTAINER_CLICK, chestRef, oldBound,
            Collections.singletonMap(MotorParameterKeys.SOURCE_SLOT, "0"));
        Assertions.assertFalse(motor.evaluateFeasibility(staleClick).feasible());
        Assertions.assertEquals(
            ActionOutcomeState.NOT_SENT,
            motor.executeAtomic(MotorTestHarness.permitFrom(staleClick, clock)).state());

        ActionRequest staleClose = MotorTestHarness.atomicRequest(
            "stale-close", taskId, ActionKind.CLOSE_CONTAINER, chestRef, oldBound,
            Collections.<String, String>emptyMap());
        Assertions.assertFalse(motor.evaluateFeasibility(staleClose).feasible());
        Assertions.assertEquals(
            ActionOutcomeState.NOT_SENT,
            motor.executeAtomic(MotorTestHarness.permitFrom(staleClose, clock)).state());

        Assertions.assertEquals(0, player.windowClickCount, "Must never click player's new window");
        Assertions.assertEquals(0, player.closeWindowCount, "Must never close player's new window");
    }
}
