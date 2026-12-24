package com.gtnhflow.platform.motor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.internal.motor.MotorPrecheckResult;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.motor.adapter.Ae2TerminalProtocolAdapter;
import com.gtnhflow.platform.motor.adapter.DirectBlockStorageAdapter;
import com.gtnhflow.platform.motor.adapter.ModularUiProtocolAdapter;
import com.gtnhflow.platform.motor.adapter.NeiOverlayProtocolAdapter;

/**
 * M02 acceptance tests: delayed/out-of-order/duplicate/timeout receipts, send exceptions, and
 * Type B (AE2/MUI/NEI) + Type C (StorageDrawers / GT Fluid Tank) protocol verification.
 */
final class MotorM02ReceiptsAndProtocolsTest {

    private static final ItemKey IRON_INGOT = new ItemKey("minecraft:iron_ingot", 0);
    private static final FluidKey WATER = new FluidKey("water");

    @Test
    void delayedOutOfOrderDuplicateAndTimeoutReceiptsNeverResendOrDoubleSettle() {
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

        SessionId sessionId = new SessionId("sess-m02");
        TaskId taskId = new TaskId("task-m02");
        TargetRef chestRef = MotorTestHarness.target(sessionId, chestPos, "chest:2,64,0");
        motor.onSessionStarted(sessionId, new DimensionId(0), clock.epochMillis());

        // Bind container windowId=5
        ActionRequest openReq = MotorTestHarness.atomicRequest(
            "open", taskId, ActionKind.OPEN_CONTAINER, chestRef, null,
            Collections.singletonMap(MotorParameterKeys.EXPECTED_CONTAINER_TYPE, "ContainerChest"));
        motor.executeAtomic(MotorTestHarness.permitFrom(openReq, clock));
        player.openWindowId = 5;
        player.openContainerType = "ContainerChest";
        motor.onWindowOpen(new ContainerWindowEvent(5, "ContainerChest", chestPos, clock.monotonicNanos()));
        ContainerSessionId bound = motor.activeContainerSession().get();

        List<SlotSnapshot> chestInitial = Collections.singletonList(SlotSnapshot.occupied(0, IRON_INGOT, 8L));
        List<SlotSnapshot> invInitial = MotorTestHarness.emptyPlayerInventory(36);
        player.containerSlots = chestInitial;
        player.playerInventorySlots = invInitial;
        motor.onWindowItemsSynced(5, chestInitial, invInitial, SlotSnapshot.empty(0), clock.monotonicNanos());
        reports.atomicReports.clear();

        // Dispatch click #1 (actionNumber=1) with 500ms receipt timeout
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put(MotorParameterKeys.SOURCE_SLOT, "0");
        params.put(MotorParameterKeys.CLICK_MODE, "1");
        params.put(MotorParameterKeys.EXPECTED_ITEM_REGISTRY, "minecraft:iron_ingot");
        params.put(MotorParameterKeys.EXPECTED_DELTA_UNITS, "8");
        params.put(MotorParameterKeys.RECEIPT_TIMEOUT_MS, "500");
        ActionRequest click1 = MotorTestHarness.atomicRequest("click-1", taskId, ActionKind.CONTAINER_CLICK, chestRef, bound, params);
        Assertions.assertEquals(ActionOutcomeState.PENDING, motor.executeAtomic(MotorTestHarness.permitFrom(click1, clock)).state());

        // While PENDING, a second click MUST be rejected at G06 (single in-flight click) and never sent
        ActionRequest click2 = MotorTestHarness.atomicRequest("click-2", taskId, ActionKind.CONTAINER_CLICK, chestRef, bound, params);
        MotorPrecheckResult secondCheck = motor.evaluateFeasibility(click2);
        Assertions.assertFalse(secondCheck.feasible());
        Assertions.assertEquals(MotorReasonCodes.IN_FLIGHT_CLICK_ACTIVE, secondCheck.reasonCode());
        Assertions.assertEquals(1, player.windowClickCount);

        // Out-of-order / mismatched actionNumber & windowId receipts must be ignored
        motor.onTransactionConfirmed(5, (short) 99, true, clock.monotonicNanos());
        motor.onTransactionConfirmed(9, (short) 1, true, clock.monotonicNanos());
        Assertions.assertTrue(reports.atomicReports.isEmpty());

        // Advance past timeout -> transitions to UNKNOWN (RECEIPT_TIMEOUT)
        clock.advanceMillis(600L);
        motor.onClientTick(clock.monotonicNanos());
        Assertions.assertEquals(1, reports.atomicReports.size());
        Assertions.assertEquals(ActionOutcomeState.UNKNOWN, reports.atomicReports.get(0).state());
        Assertions.assertEquals(MotorReasonCodes.RECEIPT_TIMEOUT, reports.atomicReports.get(0).reasonCode());

        // Late S32(true) after timeout MUST be ignored (no duplicate settlement)
        motor.onTransactionConfirmed(5, (short) 1, true, clock.monotonicNanos());
        Assertions.assertEquals(1, reports.atomicReports.size());
    }

    @Test
    void ae2TerminalNeverSettlesOnMeNetworkTotalAloneAndConfirmsOnPlayerDelta() {
        MotorTestHarness.FakeMotorClock clock = new MotorTestHarness.FakeMotorClock();
        BlockPos3 termPos = new BlockPos3(2, 64, 0);
        MotorTestHarness.GridWorldTopology topo = new MotorTestHarness.GridWorldTopology()
            .withFlatFloor(63, -2, 6, -4, 4)
            .withSolid(termPos);
        MotorTestHarness.FakeMotorPlayerController player = new MotorTestHarness.FakeMotorPlayerController(topo);
        MotorTestHarness.RecordingMotorReportListener reports = new MotorTestHarness.RecordingMotorReportListener();

        PlatformMotorService motor = new PlatformMotorService(
            clock,
            player,
            new MotorTestHarness.RecordingDiagnosticsSink(),
            new MotorTestHarness.FakePermitIssuer()::renewLease,
            MotorTestHarness.availableTestAdapters());
        motor.setReportListener(reports);

        SessionId sessionId = new SessionId("sess-ae2");
        TaskId taskId = new TaskId("task-ae2");
        TargetRef termRef = MotorTestHarness.target(sessionId, termPos, "ae2:term");
        motor.onSessionStarted(sessionId, new DimensionId(0), clock.epochMillis());

        // Bind AE2 terminal window
        motor.executeAtomic(MotorTestHarness.permitFrom(
            MotorTestHarness.atomicRequest("open-ae2", taskId, ActionKind.OPEN_CONTAINER, termRef, null,
                Collections.singletonMap(MotorParameterKeys.EXPECTED_CONTAINER_TYPE, "appeng.container.implementations.ContainerMEMonitorable")),
            clock));
        player.openWindowId = 8;
        player.openContainerType = "appeng.container.implementations.ContainerMEMonitorable";
        motor.onWindowOpen(new ContainerWindowEvent(8, player.openContainerType, termPos, clock.monotonicNanos()));
        ContainerSessionId bound = motor.activeContainerSession().get();
        motor.onWindowItemsSynced(8, Collections.<SlotSnapshot>emptyList(), player.playerInventorySlots, SlotSnapshot.empty(0), clock.monotonicNanos());
        reports.atomicReports.clear();

        // Unverified AE2 path MUST be disabled by default
        Map<String, String> unverifiedParams = new LinkedHashMap<String, String>();
        unverifiedParams.put(MotorParameterKeys.PROTOCOL_TYPE, "CUSTOM_PACKET_ADAPTER");
        unverifiedParams.put(MotorParameterKeys.ADAPTER_ID, Ae2TerminalProtocolAdapter.ADAPTER_ID);
        unverifiedParams.put(MotorParameterKeys.EXPECTED_ITEM_REGISTRY, "minecraft:iron_ingot");
        unverifiedParams.put(MotorParameterKeys.EXPECTED_DELTA_UNITS, "16");
        ActionRequest unverifiedReq = MotorTestHarness.atomicRequest(
            "ae2-unverified", taskId, ActionKind.ATOMIC_TRANSFER, termRef, bound, unverifiedParams);
        MotorPrecheckResult unverifiedCheck = motor.evaluateFeasibility(unverifiedReq);
        Assertions.assertFalse(unverifiedCheck.feasible());
        Assertions.assertEquals(MotorReasonCodes.UNVERIFIED_PROTOCOL_PATH, unverifiedCheck.reasonCode());

        // Verified AE2 path
        Map<String, String> verifiedParams = new LinkedHashMap<String, String>(unverifiedParams);
        verifiedParams.put(MotorParameterKeys.PROTOCOL_VERIFIED, "true");
        verifiedParams.put(MotorParameterKeys.OPERATION_DIRECTION, MotorParameterKeys.DIR_WITHDRAW);
        // The current G03 contract for a native request with no explicit player keys only binds the target.
        ActionRequest incomplete = MotorTestHarness.atomicRequest(
            "native-target-only", taskId, ActionKind.ATOMIC_TRANSFER, termRef, bound, verifiedParams);
        MotorExecutionReport notSent = motor.executeAtomic(MotorTestHarness.permitFrom(incomplete, clock));
        Assertions.assertEquals(ActionOutcomeState.NOT_SENT, notSent.state());
        Assertions.assertEquals(MotorReasonCodes.RESOURCE_SCOPE_INVALID, notSent.reasonCode());
        Assertions.assertEquals(0, player.customTransferCount);

        ActionRequest req = MotorTestHarness.inventoryTransfer(
            "ae2-withdraw", taskId, termRef, bound, verifiedParams, AccessCapability.EXTRACT);
        Assertions.assertTrue(motor.evaluateFeasibility(req).feasible());
        Assertions.assertEquals(ActionOutcomeState.PENDING, motor.executeAtomic(MotorTestHarness.permitFrom(req, clock)).state());

        // 1. PacketMEInventoryUpdate reports network total decreased by 16, WITHOUT player inventory sync
        Map<String, String> networkOnlyAttrs = new LinkedHashMap<String, String>();
        networkOnlyAttrs.put(Ae2TerminalProtocolAdapter.ATTR_ME_NETWORK_DELTA_ONLY, "true");
        networkOnlyAttrs.put(Ae2TerminalProtocolAdapter.ATTR_PLAYER_INV_SYNCED, "false");
        motor.onCustomProtocolUpdate(
            Ae2TerminalProtocolAdapter.ADAPTER_ID,
            8,
            Collections.<SlotSnapshot>emptyList(),
            player.playerInventorySlots,
            SlotSnapshot.empty(0),
            networkOnlyAttrs,
            clock.monotonicNanos());
        Assertions.assertTrue(reports.atomicReports.isEmpty(), "ME network total delta alone must NEVER confirm");

        // 2. Real player inventory sync arrives showing +16 iron_ingot
        List<SlotSnapshot> invAfter = MotorTestHarness.emptyPlayerInventory(36);
        invAfter.set(0, SlotSnapshot.occupied(0, IRON_INGOT, 16L));
        player.playerInventorySlots = invAfter;
        Map<String, String> playerSyncedAttrs = Collections.singletonMap(
            Ae2TerminalProtocolAdapter.ATTR_PLAYER_INV_SYNCED, "true");
        motor.onCustomProtocolUpdate(
            Ae2TerminalProtocolAdapter.ADAPTER_ID,
            8,
            Collections.<SlotSnapshot>emptyList(),
            invAfter,
            SlotSnapshot.empty(0),
            playerSyncedAttrs,
            clock.monotonicNanos());

        Assertions.assertEquals(1, reports.atomicReports.size());
        Assertions.assertEquals(ActionOutcomeState.CONFIRMED, reports.atomicReports.get(0).state());
        Assertions.assertEquals(16L, reports.atomicReports.get(0).verifiedUnits());
    }

    @Test
    void modularUiNeiAndDrawerVerifyRetainedDeltaButTankLacksHandEvidence() {
        MotorTestHarness.FakeMotorClock clock = new MotorTestHarness.FakeMotorClock();
        BlockPos3 blockPos = new BlockPos3(2, 64, 0);
        MotorTestHarness.GridWorldTopology topo = new MotorTestHarness.GridWorldTopology()
            .withFlatFloor(63, -2, 6, -4, 4)
            .withSolid(blockPos);
        MotorTestHarness.FakeMotorPlayerController player = new MotorTestHarness.FakeMotorPlayerController(topo);
        MotorTestHarness.RecordingMotorReportListener reports = new MotorTestHarness.RecordingMotorReportListener();

        PlatformMotorService motor = new PlatformMotorService(
            clock,
            player,
            new MotorTestHarness.RecordingDiagnosticsSink(),
            new MotorTestHarness.FakePermitIssuer()::renewLease,
            MotorTestHarness.availableTestAdapters());
        motor.setReportListener(reports);

        SessionId sessionId = new SessionId("sess-proto");
        TaskId taskId = new TaskId("task-proto");
        TargetRef targetRef = MotorTestHarness.target(sessionId, blockPos, "storage:2,64,0");
        motor.onSessionStarted(sessionId, new DimensionId(0), clock.epochMillis());

        // --- Type C: StorageDrawers insert where handed-over != retained -> UNKNOWN ---
        List<SlotSnapshot> invBefore = MotorTestHarness.emptyPlayerInventory(36);
        invBefore.set(0, SlotSnapshot.occupied(0, IRON_INGOT, 16L));
        player.playerInventorySlots = invBefore;
        player.directStorage = new MotorPlayerController.DirectStorageSnapshot(
            Collections.singletonList(SlotSnapshot.occupied(0, IRON_INGOT, 100L)),
            Collections.<FluidSlotSnapshot>emptyList());

        Map<String, String> drawerParams = new LinkedHashMap<String, String>();
        drawerParams.put(MotorParameterKeys.PROTOCOL_TYPE, "DIRECT_BLOCK_INTERACTION");
        drawerParams.put(MotorParameterKeys.ADAPTER_ID, DirectBlockStorageAdapter.ADAPTER_STORAGE_DRAWERS);
        drawerParams.put(MotorParameterKeys.PROTOCOL_VERIFIED, "true");
        drawerParams.put(MotorParameterKeys.OPERATION_DIRECTION, MotorParameterKeys.DIR_DIRECT_INSERT);
        drawerParams.put(MotorParameterKeys.EXPECTED_ITEM_REGISTRY, "minecraft:iron_ingot");
        drawerParams.put(MotorParameterKeys.EXPECTED_DELTA_UNITS, "16");

        ActionRequest drawerReq = MotorTestHarness.inventoryTransfer(
            "drawer-ins", taskId, targetRef, null, drawerParams, AccessCapability.INSERT);
        Assertions.assertTrue(motor.evaluateFeasibility(drawerReq).feasible());
        Assertions.assertEquals(ActionOutcomeState.PENDING, motor.executeAtomic(MotorTestHarness.permitFrom(drawerReq, clock)).state());

        // Player handed 10 items, drawer retained 10 items (partial room: 10 of 16) -> confirmed strictly for retained 10!
        List<SlotSnapshot> invAfterPartial = MotorTestHarness.emptyPlayerInventory(36);
        invAfterPartial.set(0, SlotSnapshot.occupied(0, IRON_INGOT, 6L));
        MotorPlayerController.DirectStorageSnapshot drawerAfter = new MotorPlayerController.DirectStorageSnapshot(
            Collections.singletonList(SlotSnapshot.occupied(0, IRON_INGOT, 110L)),
            Collections.<FluidSlotSnapshot>emptyList());
        motor.onDirectBlockStorageSynced(blockPos, drawerAfter, invAfterPartial, clock.monotonicNanos());

        Assertions.assertEquals(1, reports.atomicReports.size());
        Assertions.assertEquals(ActionOutcomeState.CONFIRMED, reports.atomicReports.get(0).state());
        Assertions.assertEquals(10L, reports.atomicReports.get(0).verifiedUnits());

        // --- Type C: GT Fluid Tank direct net mB delta ---
        player.directStorage = new MotorPlayerController.DirectStorageSnapshot(
            Collections.<SlotSnapshot>emptyList(),
            Collections.singletonList(FluidSlotSnapshot.occupied(0, WATER, 4000L, 8000L)));
        Map<String, String> tankParams = new LinkedHashMap<String, String>();
        tankParams.put(MotorParameterKeys.PROTOCOL_TYPE, "DIRECT_BLOCK_INTERACTION");
        tankParams.put(MotorParameterKeys.ADAPTER_ID, DirectBlockStorageAdapter.ADAPTER_GT_TANK);
        tankParams.put(MotorParameterKeys.PROTOCOL_VERIFIED, "true");
        tankParams.put(MotorParameterKeys.OPERATION_DIRECTION, MotorParameterKeys.DIR_DIRECT_EXTRACT);
        tankParams.put(MotorParameterKeys.EXPECTED_FLUID_REGISTRY, "water");
        tankParams.put(MotorParameterKeys.EXPECTED_FLUID_DELTA_MB, "1000");

        ActionRequest tankReq = MotorTestHarness.inventoryTransfer(
            "tank-ext", taskId, targetRef, null, tankParams, AccessCapability.EXTRACT);
        // A tank total without an exact, verified hand-held item transition is insufficient.
        Assertions.assertEquals(ActionOutcomeState.NOT_SENT, motor.executeAtomic(MotorTestHarness.permitFrom(tankReq, clock)).state());
        Assertions.assertEquals(1, player.directBlockClickCount);
        motor.onDirectBlockStorageSynced(blockPos, new MotorPlayerController.DirectStorageSnapshot(
            Collections.emptyList(), Collections.singletonList(FluidSlotSnapshot.occupied(0, WATER, 3000L, 8000L))),
            invAfterPartial, clock.monotonicNanos());
        Assertions.assertEquals(1, reports.atomicReports.size());

        // --- Type B: ModularUI special slot & NEI partial verified transfer ---
        motor.executeAtomic(MotorTestHarness.permitFrom(
            MotorTestHarness.atomicRequest("open-mui", taskId, ActionKind.OPEN_CONTAINER, targetRef, null,
                Collections.singletonMap(MotorParameterKeys.EXPECTED_CONTAINER_TYPE, "com.cleanroommc.modularui.screen.ModularContainer")),
            clock));
        player.openWindowId = 12;
        player.openContainerType = "com.cleanroommc.modularui.screen.ModularContainer";
        motor.onWindowOpen(new ContainerWindowEvent(12, player.openContainerType, blockPos, clock.monotonicNanos()));
        ContainerSessionId muiSession = motor.activeContainerSession().get();
        List<SlotSnapshot> muiContBefore = Collections.singletonList(SlotSnapshot.occupied(0, IRON_INGOT, 4L));
        List<SlotSnapshot> muiInvBefore = MotorTestHarness.emptyPlayerInventory(36);
        player.containerSlots = muiContBefore;
        player.playerInventorySlots = muiInvBefore;
        motor.onWindowItemsSynced(12, muiContBefore, muiInvBefore, SlotSnapshot.empty(0), clock.monotonicNanos());
        reports.atomicReports.clear();

        Map<String, String> muiParams = new LinkedHashMap<String, String>();
        muiParams.put(MotorParameterKeys.PROTOCOL_TYPE, "CUSTOM_PACKET_ADAPTER");
        muiParams.put(MotorParameterKeys.ADAPTER_ID, ModularUiProtocolAdapter.ADAPTER_ID);
        muiParams.put(MotorParameterKeys.PROTOCOL_VERIFIED, "true");
        muiParams.put(MotorParameterKeys.OPERATION_DIRECTION, MotorParameterKeys.DIR_WITHDRAW);
        muiParams.put(MotorParameterKeys.SOURCE_SLOT, "0");
        muiParams.put(MotorParameterKeys.EXPECTED_ITEM_REGISTRY, "minecraft:iron_ingot");
        muiParams.put(MotorParameterKeys.EXPECTED_DELTA_UNITS, "4");
        ActionRequest muiReq = MotorTestHarness.inventoryTransfer(
            "mui-pull", taskId, targetRef, muiSession, muiParams, AccessCapability.EXTRACT);
        Assertions.assertEquals(ActionOutcomeState.PENDING, motor.executeAtomic(MotorTestHarness.permitFrom(muiReq, clock)).state());

        List<SlotSnapshot> muiContAfter = Collections.singletonList(SlotSnapshot.empty(0));
        List<SlotSnapshot> muiInvAfter = MotorTestHarness.emptyPlayerInventory(36);
        muiInvAfter.set(0, SlotSnapshot.occupied(0, IRON_INGOT, 4L));
        motor.onCustomProtocolUpdate(
            ModularUiProtocolAdapter.ADAPTER_ID,
            12,
            muiContAfter,
            muiInvAfter,
            SlotSnapshot.empty(0),
            Collections.singletonMap(ModularUiProtocolAdapter.ATTR_SERVER_SYNC_ACK, "true"),
            clock.monotonicNanos());
        Assertions.assertEquals(1, reports.atomicReports.size());
        Assertions.assertEquals(ActionOutcomeState.CONFIRMED, reports.atomicReports.get(0).state());
        Assertions.assertEquals(4L, reports.atomicReports.get(0).verifiedUnits());

        // NEI overlay partial verified fill (requested 9, verified 8)
        player.containerSlots = Collections.singletonList(SlotSnapshot.empty(0));
        List<SlotSnapshot> neiInvBefore = MotorTestHarness.emptyPlayerInventory(36);
        neiInvBefore.set(0, SlotSnapshot.occupied(0, IRON_INGOT, 9L));
        player.playerInventorySlots = neiInvBefore;
        motor.onWindowItemsSynced(12, player.containerSlots, neiInvBefore, SlotSnapshot.empty(0), clock.monotonicNanos());

        Map<String, String> neiParams = new LinkedHashMap<String, String>();
        neiParams.put(MotorParameterKeys.PROTOCOL_TYPE, "CUSTOM_PACKET_ADAPTER");
        neiParams.put(MotorParameterKeys.OPERATION_DIRECTION, MotorParameterKeys.DIR_DEPOSIT);
        neiParams.put(MotorParameterKeys.ADAPTER_ID, NeiOverlayProtocolAdapter.ADAPTER_ID);
        neiParams.put(MotorParameterKeys.PROTOCOL_VERIFIED, "true");
        neiParams.put(MotorParameterKeys.EXPECTED_ITEM_REGISTRY, "minecraft:iron_ingot");
        neiParams.put(MotorParameterKeys.EXPECTED_DELTA_UNITS, "9");
        ActionRequest neiReq = MotorTestHarness.inventoryTransfer(
            "nei-fill", taskId, targetRef, muiSession, neiParams, AccessCapability.INSERT);
        Assertions.assertEquals(ActionOutcomeState.PENDING, motor.executeAtomic(MotorTestHarness.permitFrom(neiReq, clock)).state());

        List<SlotSnapshot> neiContAfter = Collections.singletonList(SlotSnapshot.occupied(0, IRON_INGOT, 8L));
        List<SlotSnapshot> neiInvAfter = MotorTestHarness.emptyPlayerInventory(36);
        neiInvAfter.set(0, SlotSnapshot.occupied(0, IRON_INGOT, 1L));
        motor.onCustomProtocolUpdate(
            NeiOverlayProtocolAdapter.ADAPTER_ID,
            12,
            neiContAfter,
            neiInvAfter,
            SlotSnapshot.empty(0),
            Collections.singletonMap(NeiOverlayProtocolAdapter.ATTR_SYNC_COMPLETE, "true"),
            clock.monotonicNanos());
        Assertions.assertEquals(2, reports.atomicReports.size());
        Assertions.assertEquals(ActionOutcomeState.CONFIRMED, reports.atomicReports.get(1).state());
        Assertions.assertEquals(8L, reports.atomicReports.get(1).verifiedUnits());
    }
}
