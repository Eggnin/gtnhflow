package com.gtnhflow.platform.motor;

import static com.gtnhflow.api.publicapi.action.ActionOutcomeState.CONFIRMED;
import static com.gtnhflow.api.publicapi.action.ActionOutcomeState.NOT_SENT;
import static com.gtnhflow.api.publicapi.action.ActionOutcomeState.PENDING;
import static com.gtnhflow.api.publicapi.action.ActionOutcomeState.REJECTED;
import static com.gtnhflow.api.publicapi.action.ActionOutcomeState.UNKNOWN;
import static com.gtnhflow.platform.motor.MotorParameterKeys.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.motor.adapter.MotorAdapterRegistry;

final class MotorM04M06ReconciliationTest {

    private static final ItemKey IRON = new ItemKey("minecraft:iron_ingot", 0);
    private static final ItemKey GOLD = new ItemKey("minecraft:gold_ingot", 0);
    private final MotorTestHarness.FakeMotorClock clock = new MotorTestHarness.FakeMotorClock();
    private final BlockPos3 pos = new BlockPos3(2, 64, 0);
    private final MotorTestHarness.GridWorldTopology topology = new MotorTestHarness.GridWorldTopology()
        .withFlatFloor(63, -2, 8, -3, 3).withChest(pos, MotorWorldTopology.ChestKind.NORMAL_CHEST);
    private final MotorTestHarness.FakeMotorPlayerController player = new MotorTestHarness.FakeMotorPlayerController(topology);
    private final MotorTestHarness.RecordingMotorReportListener listener = new MotorTestHarness.RecordingMotorReportListener();
    private final MotorTestHarness.RecordingDiagnosticsSink sink = new MotorTestHarness.RecordingDiagnosticsSink();
    private final PlatformMotorService motor = new PlatformMotorService(clock, player, sink, null, Collections.emptyList());
    private final SessionId session = new SessionId("s");
    private final TargetRef target = MotorTestHarness.target(session, pos, "chest");
    private final TaskId task = new TaskId("t");
    private ContainerSessionId window;

    MotorM04M06ReconciliationTest() {
        motor.setReportListener(listener);
        motor.onSessionStarted(session, new DimensionId(0), clock.epochMillis());
    }

    private ActionRequest openRequest() {
        return MotorTestHarness.atomicRequest("open", task, ActionKind.OPEN_CONTAINER, target, null,
            Collections.singletonMap(EXPECTED_CONTAINER_TYPE, "ContainerChest"));
    }

    private MotorExecutionReport execute(ActionRequest request) {
        return motor.executeAtomic(MotorTestHarness.permitFrom(request, clock));
    }

    private void bind() {
        assertEquals(PENDING, execute(openRequest()).state());
        player.openWindowId = 3;
        player.openContainerType = "ContainerChest";
        assertEquals(ContainerHookDecision.SUPPRESS_GUI_OPEN, motor.onWindowOpen(
            new ContainerWindowEvent(3, player.openContainerType, pos, clock.monotonicNanos())));
        window = motor.activeContainerSession().get();
        // Display order is different from the window slot number.
        player.containerSlots = Arrays.asList(SlotSnapshot.empty(1), SlotSnapshot.occupied(0, IRON, 16));
    }

    private void sync() {
        motor.onWindowItemsSynced(3, player.containerSlots, player.playerInventorySlots, player.cursorSlot, clock.monotonicNanos());
    }

    private void open() {
        bind();
        sync();
        assertEquals(CONFIRMED, onlyReport().state());
        listener.atomicReports.clear();
    }

    private ActionRequest click(String direction) {
        Map<String, String> params = new LinkedHashMap<>();
        boolean place = DIR_PLACE_FROM_CURSOR.equals(direction);
        params.put(OPERATION_DIRECTION, direction);
        params.put(place ? TARGET_SLOT : SOURCE_SLOT, "0");
        params.put(CLICK_MODE, DIR_WITHDRAW.equals(direction) ? "1" : "0");
        params.put(EXPECTED_ITEM_REGISTRY, IRON.registryName());
        params.put(EXPECTED_DELTA_UNITS, "16");
        params.put(RECEIPT_TIMEOUT_MS, "500");
        params.put(RESYNC_TIMEOUT_MS, "100");
        return MotorTestHarness.atomicRequest(direction, task, ActionKind.CONTAINER_CLICK, target, window, params);
    }

    private void start(String direction) {
        open();
        ActionRequest request = click(direction);
        assertTrue(motor.evaluateFeasibility(request).feasible());
        assertEquals(PENDING, execute(request).state());
        assertEquals(0, player.lastWindowSlot);
    }

    private void receipt(boolean accepted) {
        motor.onTransactionConfirmed(3, (short) 1, accepted, clock.monotonicNanos());
    }

    private void withdraw() {
        player.containerSlots = Arrays.asList(SlotSnapshot.empty(0), SlotSnapshot.empty(1));
        player.playerInventorySlots.set(0, SlotSnapshot.occupied(0, IRON, 16));
    }

    private void pickup() {
        player.containerSlots = Arrays.asList(SlotSnapshot.empty(0), SlotSnapshot.empty(1));
        player.cursorSlot = SlotSnapshot.occupied(0, IRON, 16);
    }

    private MotorExecutionReport onlyReport() {
        assertEquals(1, listener.atomicReports.size());
        return listener.atomicReports.get(0);
    }

    @Test
    void legacyPermitCannotClaimAReadOnlyOrImplicitResourceScope() {
        ActionRequest request = openRequest();
        long now = clock.monotonicNanos();
        ActionPermit legacy = new ActionPermit("legacy", request.actionId(), session, task, request.generation(),
            request.actionKind(), target, null, request.parameters(), now, now + MotorTestHarness.TICK_NANOS);
        MotorExecutionReport refused = motor.executeAtomic(legacy);
        assertEquals(NOT_SENT, refused.state());
        assertEquals(MotorReasonCodes.RESOURCE_SCOPE_INVALID, refused.reasonCode());
        assertEquals(0, player.openRightClickCount);
        assertTrue(sink.events.stream().anyMatch(event -> event.reasonCode().equals(refused.reasonCode())));
    }

    @Test
    void openReportsCanonicalTargetAndExcludesAuxiliaryLock() {
        ResourceKey physical = new ResourceKey("block", new DimensionId(0), "both");
        Map<ResourceKey, ResourceKey> bindings = new LinkedHashMap<>();
        bindings.put(target.resourceKey(), physical);
        bindings.put(MotorTestHarness.CURSOR, MotorTestHarness.CURSOR);
        ActionPermit permit = MotorTestHarness.scopedPermit(openRequest(), clock, bindings, Collections.singleton(physical));
        MotorExecutionReport pending = motor.executeAtomic(permit);
        assertEquals(PENDING, pending.state());
        assertEquals(Collections.singleton(physical), pending.affectedResources());
        motor.revokeTask(session, task, TaskGeneration.INITIAL, "stop");
        assertEquals(UNKNOWN, onlyReport().state());
        assertEquals(Collections.singleton(physical), onlyReport().affectedResources());
    }

    @Test
    void confirmedWindowReleasedWithoutClosingOrTouchingCarriedStack() {
        open();
        motor.revokeTask(session, task, TaskGeneration.INITIAL.next(), "other generation");
        assertEquals(window, motor.activeContainerSession().get());
        SlotSnapshot held = SlotSnapshot.occupied(0, GOLD, 1);
        player.cursorSlot = held;
        motor.revokeTask(session, task, TaskGeneration.INITIAL, "cancel");
        assertFalse(motor.activeContainerSession().isPresent());
        assertTrue(listener.atomicReports.isEmpty());
        assertSame(held, player.cursorSlot);
        assertEquals(3, player.openWindowId);
        assertEquals(0, player.closeWindowCount);
        assertEquals(0, player.windowClickCount);
    }

    @Test
    void scopedCancelDuringClickKeepsCursorAndIgnoresLateReceipts() {
        start(DIR_PICKUP_TO_CURSOR);
        pickup();
        SlotSnapshot carried = player.cursorSlot;
        motor.revokeTask(session, new TaskId("other"), TaskGeneration.INITIAL, "other");
        assertEquals(window, motor.activeContainerSession().get());
        motor.revokeTask(session, task, TaskGeneration.INITIAL, "cancel");
        receipt(true);
        sync();
        assertEquals(UNKNOWN, onlyReport().state());
        assertEquals(new HashSet<>(Arrays.asList(target.resourceKey(), MotorTestHarness.CURSOR)),
            onlyReport().affectedResources());
        assertFalse(motor.activeContainerSession().isPresent());
        assertSame(carried, player.cursorSlot);
        assertEquals(1, player.windowClickCount);
        assertEquals(0, player.closeWindowCount);
    }

    @Test
    void pickupCannotTreatCursorAsAnExclusionOnlyLock() {
        open();
        Map<ResourceKey, ResourceKey> incomplete = new LinkedHashMap<>();
        incomplete.put(target.resourceKey(), target.resourceKey());
        incomplete.put(MotorTestHarness.CURSOR, MotorTestHarness.CURSOR);
        MotorExecutionReport refused = motor.executeAtomic(MotorTestHarness.scopedPermit(
            click(DIR_PICKUP_TO_CURSOR), clock, incomplete, Collections.singleton(target.resourceKey())));
        assertEquals(NOT_SENT, refused.state());
        assertEquals(MotorReasonCodes.RESOURCE_SCOPE_INVALID, refused.reasonCode());
        assertEquals(0, player.windowClickCount);
    }

    @Test
    void playerSlotMustMatchTheAuthorizedDestinationWhenPlacing() {
        start(DIR_PICKUP_TO_CURSOR);
        pickup();
        receipt(true);
        Map<ResourceKey, ResourceKey> bindings = new LinkedHashMap<>();
        bindings.put(target.resourceKey(), target.resourceKey());
        bindings.put(MotorTestHarness.CURSOR, MotorTestHarness.CURSOR);
        bindings.put(MotorTestHarness.playerSlot(1), MotorTestHarness.playerSlot(1));
        MotorExecutionReport refused = motor.executeAtomic(MotorTestHarness.scopedPermit(click(DIR_PLACE_FROM_CURSOR),
            clock, bindings, new HashSet<>(Arrays.asList(MotorTestHarness.CURSOR, MotorTestHarness.playerSlot(1)))));
        assertEquals(NOT_SENT, refused.state());
        assertEquals(MotorReasonCodes.RESOURCE_SCOPE_INVALID, refused.reasonCode());
        assertEquals(1, player.windowClickCount);
        assertEquals(SlotSnapshot.occupied(0, IRON, 16), player.cursorSlot);
    }

    @Test
    void quickTransferNeedsAllThirtySixDifferentPlayerSlots() {
        open();
        Map<ResourceKey, ResourceKey> bindings = new LinkedHashMap<>();
        bindings.put(target.resourceKey(), target.resourceKey());
        for (int i = 0; i < 36; i++) {
            bindings.put(MotorTestHarness.playerSlot(i), MotorTestHarness.playerSlot(Math.min(34, i)));
        }
        MotorExecutionReport refused = motor.executeAtomic(MotorTestHarness.scopedPermit(
            click(DIR_WITHDRAW), clock, bindings, new HashSet<>(bindings.values())));
        assertEquals(NOT_SENT, refused.state());
        assertEquals(MotorReasonCodes.RESOURCE_SCOPE_INVALID, refused.reasonCode());
        assertEquals(0, player.windowClickCount);
    }

    @Test
    void negativeReceiptNeedsFreshResyncAndDuplicatesCannotExtendIt() {
        start(DIR_WITHDRAW);
        clock.advanceMillis(5);
        receipt(false);
        withdraw();
        receipt(true);
        motor.onWindowItemsSynced(3, player.containerSlots, player.playerInventorySlots, player.cursorSlot,
            clock.monotonicNanos() - 1);
        clock.advanceMillis(90);
        receipt(false);
        assertTrue(listener.atomicReports.isEmpty());
        assertFalse(motor.evaluateFeasibility(click(DIR_WITHDRAW)).feasible());
        clock.advanceMillis(11);
        sync();
        assertEquals(UNKNOWN, onlyReport().state());
        assertEquals(MotorReasonCodes.S32_RESYNC_TIMEOUT, onlyReport().reasonCode());
        assertEquals(1, player.windowClickCount);
    }

    @Test
    void negativeReceiptAndUnchangedRelatedSlotsProveRejection() {
        start(DIR_WITHDRAW);
        receipt(false);
        player.containerSlots.set(0, SlotSnapshot.occupied(1, GOLD, 7));
        sync();
        assertEquals(REJECTED, onlyReport().state());
        assertTrue(onlyReport().unrelatedMutationObserved());
        assertEquals(0, onlyReport().verifiedUnits());
    }

    @Test
    void negativeReceiptResyncCanProvePickupAndExactlyOneMappedPlacement() {
        start(DIR_PICKUP_TO_CURSOR);
        receipt(false);
        pickup();
        sync();
        receipt(true);
        sync();
        assertEquals(CONFIRMED, onlyReport().state());
        assertEquals(MotorReasonCodes.S32_RESYNC_CONFIRMED, onlyReport().reasonCode());
        ActionRequest place = click(DIR_PLACE_FROM_CURSOR);
        assertTrue(motor.evaluateFeasibility(place).feasible());
        assertEquals(PENDING, execute(place).state());
        assertEquals(29, player.lastWindowSlot);
        assertEquals(NOT_SENT, execute(place).state());
        assertEquals(2, player.windowClickCount);
    }

    @Test
    void negativeReceiptWithUnexplainedCursorIsUnknown() {
        start(DIR_PICKUP_TO_CURSOR);
        receipt(false);
        player.cursorSlot = SlotSnapshot.occupied(0, IRON, 16);
        sync();
        assertEquals(UNKNOWN, onlyReport().state());
        assertFalse(motor.activeContainerSession().isPresent());
        assertEquals(1, player.windowClickCount);
    }

    @Test
    void unrelatedContainerChangeRetainsSettlementAndDiagnosticEvidence() {
        start(DIR_WITHDRAW);
        withdraw();
        player.containerSlots.set(1, SlotSnapshot.occupied(1, GOLD, 7));
        receipt(true);
        assertEquals(CONFIRMED, onlyReport().state());
        assertEquals(16, onlyReport().verifiedUnits());
        assertTrue(onlyReport().unrelatedMutationObserved());
        assertTrue(sink.events.stream().anyMatch(e -> e.reasonCode().equals("UNRELATED_SLOT_MUTATION")));
        Map<String, String> details = sink.events.get(sink.events.size() - 1).details();
        assertEquals("1", details.get("openSequence"));
        assertEquals("1", details.get("actionNumber"));
        assertTrue(details.get("before.container").contains("iron_ingot"));
        assertTrue(details.get("after.player").contains("iron_ingot"));
        assertTrue(details.get("after.cursor").contains("EMPTY"));
    }

    @Test
    void replacementAtSourceIsNotAValidPickupEvenIfCountMatches() {
        start(DIR_PICKUP_TO_CURSOR);
        pickup();
        player.containerSlots.set(0, SlotSnapshot.occupied(0, GOLD, 16));
        receipt(true);
        assertEquals(UNKNOWN, onlyReport().state());
        assertEquals(39, onlyReport().beforeSlots().size());
        assertEquals(39, onlyReport().afterSlots().size());
        assertEquals(2, onlyReport().affectedResources().size());
        assertTrue(onlyReport().affectedResources().contains(target.resourceKey()));
        assertTrue(onlyReport().affectedResources().contains(MotorTestHarness.CURSOR));
        assertFalse(motor.activeContainerSession().isPresent());
    }

    @Test
    void placementInWrongInventorySlotCannotPassByNetCount() {
        start(DIR_PICKUP_TO_CURSOR);
        pickup();
        receipt(true);
        assertEquals(CONFIRMED, onlyReport().state());
        listener.atomicReports.clear();
        assertEquals(PENDING, execute(click(DIR_PLACE_FROM_CURSOR)).state());
        player.cursorSlot = SlotSnapshot.empty(0);
        player.playerInventorySlots.set(2, SlotSnapshot.occupied(2, IRON, 16));
        motor.onTransactionConfirmed(3, (short) 2, true, clock.monotonicNanos());
        assertEquals(UNKNOWN, onlyReport().state());
    }

    @Test
    void partialSyncAndMissingSlotsDoNotMeanEmpty() {
        start(DIR_WITHDRAW);
        player.containerSlots = Collections.singletonList(SlotSnapshot.empty(1));
        receipt(true);
        assertTrue(listener.atomicReports.isEmpty());
        player.containerSlots = Arrays.asList(SlotSnapshot.empty(0), SlotSnapshot.empty(1));
        sync();
        assertTrue(listener.atomicReports.isEmpty());
        withdraw();
        sync();
        assertEquals(CONFIRMED, onlyReport().state());
        assertEquals(1, player.windowClickCount);
    }

    @Test
    void missingCursorAndDuplicateSlotNumbersNeverEstablishBaseline() {
        bind();
        motor.onWindowItemsSynced(3, player.containerSlots, player.playerInventorySlots, null, clock.monotonicNanos());
        player.cursorSlot = SlotSnapshot.unknown(0);
        sync();
        player.cursorSlot = SlotSnapshot.empty(0);
        player.containerSlots = Arrays.asList(SlotSnapshot.empty(0), SlotSnapshot.empty(0));
        sync();
        assertTrue(listener.atomicReports.isEmpty());
        assertEquals(NOT_SENT, execute(click(DIR_WITHDRAW)).state());
        clock.advanceMillis(2001);
        motor.onClientTick(clock.monotonicNanos());
        assertEquals(UNKNOWN, onlyReport().state());
        assertFalse(motor.activeContainerSession().isPresent());
    }

    @Test
    void cursorMayNotBeClaimedFromAnUnsolicitedSync() {
        open();
        pickup();
        sync();
        assertEquals(NOT_SENT, execute(click(DIR_PLACE_FROM_CURSOR)).state());
        assertEquals(0, player.windowClickCount);
    }

    @Test
    void inFlightStopPreservesRealCursorAndIgnoresLateReceipts() {
        start(DIR_PICKUP_TO_CURSOR);
        pickup();
        motor.releaseAllSimulatedInputs(MotorReasonCodes.EMERGENCY_STOPPED);
        receipt(true);
        sync();
        clock.advanceMillis(2000);
        motor.onClientTick(clock.monotonicNanos());
        assertEquals(UNKNOWN, onlyReport().state());
        assertEquals(SlotSnapshot.occupied(0, IRON, 16), player.cursorSlot);
        assertEquals(1, player.windowClickCount);
        assertEquals(0, player.closeWindowCount);
        assertFalse(motor.activeContainerSession().isPresent());
    }

    @Test
    void staleOrLateS32CannotSettleEvenBeforeNextTick() {
        start(DIR_WITHDRAW);
        withdraw();
        motor.onTransactionConfirmed(3, (short) 1, true, clock.monotonicNanos() - 1);
        assertTrue(listener.atomicReports.isEmpty());
        clock.advanceMillis(501);
        receipt(true);
        assertEquals(UNKNOWN, onlyReport().state());
        assertEquals(MotorReasonCodes.RECEIPT_TIMEOUT, onlyReport().reasonCode());
    }

    @Test
    void changedLiveWindowInvalidatesPendingClick() {
        start(DIR_WITHDRAW);
        withdraw();
        player.openContainerType = "OtherContainer";
        receipt(true);
        assertEquals(UNKNOWN, onlyReport().state());
        assertFalse(motor.activeContainerSession().isPresent());
    }

    @Test
    void oldSessionAndMissingTargetCannotBind() {
        assertEquals(PENDING, execute(openRequest()).state());
        player.openWindowId = 3;
        player.openContainerType = "ContainerChest";
        assertEquals(ContainerHookDecision.PASS_THROUGH, motor.onWindowOpen(
            new ContainerWindowEvent(3, player.openContainerType, null, clock.monotonicNanos())));
        assertEquals(UNKNOWN, onlyReport().state());
        assertFalse(motor.activeContainerSession().isPresent());
        player.openWindowId = 0;
        motor.onSessionStarted(new SessionId("next"), new DimensionId(0), clock.epochMillis());
        assertFalse(motor.evaluateFeasibility(openRequest()).feasible());
        assertEquals(NOT_SENT, execute(openRequest()).state());
        assertEquals(1, player.openRightClickCount);
    }

    @ParameterizedTest
    @ValueSource(strings = { DIR_WITHDRAW, DIR_PICKUP_TO_CURSOR, DIR_PLACE_FROM_CURSOR })
    void insertAuthorizationCannotExtract(String direction) {
        open();
        ActionRequest wrong = MotorTestHarness.atomicRequest("wrong", task, ActionKind.CONTAINER_CLICK,
            target, window, click(direction).parameters(), AccessCapability.INSERT);
        assertEquals("ACCESS_DENIED", motor.evaluateFeasibility(wrong).reasonCode());
        assertEquals(0, player.windowClickCount);
    }

    @Test
    void noProtocolMayBeEnabledByRequestFlags() {
        player.verifiedWindow = false;
        Map<String, String> flags = new LinkedHashMap<>(openRequest().parameters());
        flags.put(PROTOCOL_VERIFIED, "true");
        flags.put(S32_VERIFIED_CLICK_MODE, "true");
        flags.put(OPERATION_DIRECTION, DIR_WITHDRAW);
        flags.put(SOURCE_SLOT, "0");
        ActionRequest forged = MotorTestHarness.atomicRequest("forged", task, ActionKind.OPEN_CONTAINER, target, null, flags);
        assertFalse(motor.evaluateFeasibility(forged).feasible());
        assertEquals(NOT_SENT, execute(forged).state());
        assertEquals(0, player.openRightClickCount);
        MotorAdapterRegistry.createDefault().adapters().forEach(adapter -> assertFalse(adapter.isPathVerified(flags)));
    }

    @Test
    void occupiedInventoryAndNbtMismatchAreRejectedBeforeDispatch() {
        for (int i = 0; i < 36; i++) {
            player.playerInventorySlots.set(i, SlotSnapshot.occupied(i, GOLD, 64));
        }
        open();
        assertEquals(MotorReasonCodes.INVENTORY_FULL, motor.evaluateFeasibility(click(DIR_WITHDRAW)).reasonCode());
        player.playerInventorySlots.set(0, SlotSnapshot.empty(0));
        ItemKey tagged = new ItemKey(IRON.registryName(), 0, new NbtDigest("a", "private-data"));
        player.containerSlots.set(1, SlotSnapshot.occupied(0, tagged, 16));
        sync();
        assertEquals(NOT_SENT, execute(click(DIR_WITHDRAW)).state());
        assertEquals(0, player.windowClickCount);
    }

    @Test
    void sendBoundaryExceptionIsUnknownAndNeverLeaksRawMessage() {
        open();
        player.failNextClickWith = new IllegalStateException("private-data");
        MotorExecutionReport result = execute(click(DIR_WITHDRAW));
        assertEquals(UNKNOWN, result.state());
        assertFalse(result.message().contains("private-data"));
        assertFalse(motor.activeContainerSession().isPresent());
        assertEquals(NOT_SENT, execute(click(DIR_WITHDRAW)).state());
    }

    @Test
    void losingCursorEvidenceEvenBrieflyRevokesPickupOwnership() {
        start(DIR_PICKUP_TO_CURSOR);
        pickup();
        receipt(true);
        player.cursorSlot = SlotSnapshot.unknown(0);
        motor.onClientTick(clock.monotonicNanos());
        player.cursorSlot = SlotSnapshot.occupied(0, IRON, 16);
        sync();
        assertEquals(NOT_SENT, execute(click(DIR_PLACE_FROM_CURSOR)).state());
        assertEquals(1, player.windowClickCount);
    }

    @Test
    void dropAndOutsideClickNeverSend() {
        open();
        Map<String, String> params = new LinkedHashMap<>(click(DIR_WITHDRAW).parameters());
        params.put(CLICK_MODE, "4");
        ActionRequest drop = MotorTestHarness.atomicRequest("drop", task, ActionKind.CONTAINER_CLICK, target, window, params);
        assertEquals(MotorReasonCodes.FORBIDDEN_DROP_ACTION, execute(drop).reasonCode());
        params.put(CLICK_MODE, "0");
        params.put(SOURCE_SLOT, "-999");
        ActionRequest outside = MotorTestHarness.atomicRequest("outside", task, ActionKind.CONTAINER_CLICK, target, window, params);
        assertEquals(MotorReasonCodes.FORBIDDEN_DROP_ACTION, execute(outside).reasonCode());
        assertEquals(0, player.windowClickCount);
    }
}
