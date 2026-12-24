package com.gtnhflow.platform.perception;

import static com.gtnhflow.platform.perception.PerceptionTestHarness.NETHER;
import static com.gtnhflow.platform.perception.PerceptionTestHarness.OVERWORLD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.TelemetryHookDecision;
import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.probe.ProbeCompletionEvent;
import com.gtnhflow.api.internal.probe.ProbeCompletionState;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.EvidenceState;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;

final class PerceptionLifecycleTest {

    private final PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
    private final PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
    private final PerceptionTestHarness.RecordingDiagnosticsSink diag = new PerceptionTestHarness.RecordingDiagnosticsSink();
    private final WorldPerceptionService service =
        new WorldPerceptionService(PerceptionConfig.defaults(), clock, world, null, diag);
    private final SessionId session = new SessionId("session-a");
    private final BlockPos3 pos = new BlockPos3(4, 64, 2);
    private final List<ProbeCompletionEvent> completions = new ArrayList<>();
    private TargetRef target;

    @BeforeEach
    void start() {
        service.onSessionStarted(session, OVERWORLD, clock.epochMillis());
        service.setCompletionListener(completions::add);
        world.crosshairPos = new BlockPos3(0, 63, 1);
        put(pos, 1L);
        target = resolve(pos);
        clock.advanceMs(1000);
    }

    private void put(BlockPos3 position, long token) {
        world.putBlock(OVERWORLD, PhysicalBlockInfo.builder(position)
            .blockRegistryName("minecraft:chest").tileTypeId("Chest").instanceToken(token)
            .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
            .topologyState(BlockTopologyState.INTERACTABLE).build());
    }

    private TargetRef resolve(BlockPos3 position) {
        return service.resolveTarget(OVERWORLD, position, null).orElseThrow(AssertionError::new);
    }

    private ActionPermit permit(String id) {
        return PerceptionTestHarness.probePermit("token-" + id, id, session, target, clock.monotonicNanos());
    }

    private TelemetryPacketPayload packet() {
        return PerceptionTestHarness.wailaPacket(pos, "Chest", Collections.singletonMap("active", "true"),
            clock.monotonicNanos());
    }

    private TelemetryHookDecision receive(TelemetryPacketPayload packet) throws Exception {
        FutureTask<TelemetryHookDecision> result = new FutureTask<>(() -> service.onTelemetryPacketReceived(packet));
        new Thread(result, "test-netty").start();
        return result.get(5, TimeUnit.SECONDS);
    }

    @Test
    void conflictingAliasesCannotMasqueradeAsHealthyTelemetry() {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("mWorks", "true");
        data.put("isAllowedToWork", "false");
        data.put("machineState", "READY");
        data.put("energyStored", "10");
        data.put("mStoredEnergy", "20");
        service.onTelemetryPacketReceived(PerceptionTestHarness.wailaPacket(pos, "Chest", data, clock.monotonicNanos()));
        assertEquals(EvidenceState.CONFLICTING, service.latestTelemetry(target).get().allowedToWork().state());
        assertEquals(EvidenceState.CONFLICTING, service.latestTelemetry(target).get().energyStored().state());
        assertFalse(service.latestTelemetry(target).get().attributes().containsKey("machineState"));
    }

    @Test
    void networkThreadOnlyDecidesHudAndClientCompletesOnce() throws Exception {
        Thread client = Thread.currentThread();
        service.setCompletionListener(event -> {
            assertEquals(client, Thread.currentThread());
            completions.add(event);
        });
        assertEquals(ActionOutcomeState.PENDING, service.dispatchProbe(permit("a")).state());
        assertEquals(TelemetryHookDecision.PASS_THROUGH,
            receive(PerceptionTestHarness.wailaPacket(pos, "Other", null, clock.monotonicNanos())));
        assertEquals(TelemetryHookDecision.SUPPRESS_HUD_UPDATE, receive(packet()));
        assertEquals(TelemetryHookDecision.SUPPRESS_HUD_UPDATE, receive(packet()));
        assertTrue(completions.isEmpty());
        assertFalse(service.latestTelemetry(target).isPresent());
        service.onClientTick(clock.monotonicNanos());
        assertEquals(1, completions.size());
        assertEquals(ProbeCompletionState.COMPLETED_FRESH, completions.get(0).state());
        assertTrue(service.latestTelemetry(target).isPresent());
        assertTrue(diag.hasReasonCode("WAILA_PACKET_TILE_MISMATCH"));
    }

    @Test
    void crosshairChangePublishedBeforePacketRestoresHud() throws Exception {
        service.dispatchProbe(permit("a"));
        world.crosshairPos = pos;
        service.onClientTick(clock.monotonicNanos());
        assertEquals(TelemetryHookDecision.PASS_THROUGH, receive(packet()));
        service.onClientTick(clock.monotonicNanos());
        assertEquals(1, completions.size());
    }

    @Test
    void sessionChangeDropsQueuedPacketAndOldAuthorizationEvenAtIdenticalCoordinates() throws Exception {
        service.setSpatialAccessPolicy(new SpatialAccessPolicy(Collections.singletonList(
            SpatialAccessRule.allowBlock("grant", OVERWORLD, pos, null, EnumSet.of(AccessCapability.OPEN)))));
        service.invalidateForSessionChange(session, OVERWORLD);
        assertTrue(service.evaluateSpatialAccess(target, AccessCapability.OPEN).allowed());
        receive(packet());
        service.onSessionInvalidated(session, "disconnect", clock.epochMillis());
        assertNull(service.currentDimensionId());
        assertFalse(service.canonicalResourceKey(OVERWORLD, pos).isPresent());
        service.onSessionStarted(new SessionId("session-b"), OVERWORLD, clock.epochMillis());
        service.onSessionInvalidated(session, "late", clock.epochMillis());
        clock.advanceMs(1000);
        service.onClientTick(clock.monotonicNanos());
        TargetRef next = resolve(pos);
        assertFalse(service.latestTelemetry(next).isPresent());
        assertFalse(service.evaluateSpatialAccess(next, AccessCapability.OPEN).allowed());
        assertFalse(service.evaluateSpatialAccess(target, AccessCapability.OPEN).allowed());
        assertFalse(service.latestTopology(NETHER, pos, 1).isPresent());
        assertFalse(service.resolveTarget(NETHER, pos, null).isPresent());
        assertTrue(diag.hasReasonCode("WAILA_SESSION_STALE"));
    }

    @Test
    void preDispatchAndPostDeadlinePacketsCannotCompleteProbe() throws Exception {
        TelemetryPacketPayload before = packet();
        clock.advanceMs(1);
        service.dispatchProbe(permit("a"));
        assertEquals(TelemetryHookDecision.PASS_THROUGH, receive(before));
        clock.advanceMs(PerceptionConfig.DEFAULT_PROBE_TIMEOUT_MS);
        assertEquals(TelemetryHookDecision.PASS_THROUGH, receive(packet()));
        service.onClientTick(clock.monotonicNanos());
        assertEquals(1, completions.size());
        assertEquals(ProbeCompletionState.TIMED_OUT, completions.get(0).state());
        assertFalse(service.latestTelemetry(target).isPresent());
    }

    @Test
    void replacementWithSameTileIdDoesNotInheritProbeOrPermit() throws Exception {
        service.dispatchProbe(permit("a"));
        receive(packet());
        put(pos, 2L);
        service.onClientTick(clock.monotonicNanos());
        assertTrue(completions.isEmpty());
        assertFalse(service.latestTelemetry(resolve(pos)).isPresent());
        assertTrue(diag.hasReasonCode("WAILA_PACKET_STALE"));
        clock.advanceMs(3000);
        service.onClientTick(clock.monotonicNanos());
        assertEquals(ActionOutcomeState.NOT_SENT, service.dispatchProbe(permit("b")).state());
        assertEquals(1, world.sentWailaRequests.size());
    }

    @Test
    void transportFailureHoldsSingleFlightFenceWithoutSecondCompletion() {
        world.failAfterSend = true;
        ActionPermit first = permit("a");
        assertEquals(ActionOutcomeState.UNKNOWN, service.dispatchProbe(first).state());
        assertEquals("PERMIT_REPLAYED", service.dispatchProbe(first).reasonCode());
        assertEquals("PROBE_IN_FLIGHT", service.dispatchProbe(permit("b")).reasonCode());
        assertEquals(1, world.sentWailaRequests.size());
        clock.advanceMs(3000);
        service.onClientTick(clock.monotonicNanos());
        assertFalse(service.hasInFlightProbe());
        assertTrue(completions.isEmpty());
        assertTrue(diag.hasReasonCode("PROBE_SEND_EXCEPTION"));
    }

    @Test
    void closingWindowRemovesTrustedSlotsWithoutPromotingDisplayCache() {
        service.ingestHoloInventoryCache(OVERWORLD, pos, Collections.singletonList(SlotSnapshot.empty(0)),
            Collections.emptyList());
        service.ingestAuthoritativeContainerSync(target, Collections.singletonList(SlotSnapshot.empty(1)),
            Collections.emptyList());
        assertTrue(service.latestInventory(target, TelemetrySource.CONTAINER_SYNC).get().slotOrderTrusted());
        service.notifyWindowInvalidated();
        assertFalse(service.latestInventory(target, TelemetrySource.CONTAINER_SYNC).isPresent());
        assertFalse(service.latestInventory(target, TelemetrySource.WAILA_TELEMETRY).isPresent());
        assertFalse(service.latestInventory(target, TelemetrySource.HOLO_CACHE).get().slotOrderTrusted());
    }

    @Test
    void staleReferencesCannotReappearAfterUnloadAndEndpointReadsAreIndependent() {
        TargetRef endpoint = service.resolveTarget(OVERWORLD, pos, "left").get();
        service.ingestAuthoritativeContainerSync(endpoint, Collections.singletonList(SlotSnapshot.empty(1)),
            Collections.emptyList());
        assertFalse(service.latestInventory(target, TelemetrySource.CONTAINER_SYNC).isPresent());
        assertTrue(service.latestInventory(endpoint, TelemetrySource.CONTAINER_SYNC).isPresent());
        service.notifyChunkUnloaded(OVERWORLD, 0, 0);
        assertNotEquals(target, resolve(pos));
        assertFalse(service.ingestAuthoritativeContainerSync(endpoint, Collections.emptyList(),
            Collections.emptyList()).isPresent());
        TargetRef reloaded = resolve(pos);
        service.notifyBlockChanged(OVERWORLD, pos);
        assertNotEquals(reloaded, resolve(pos));
    }

    @Test
    void partnerReplacementAndMissingChunkInvalidateBothChestHalves() {
        BlockPos3 left = new BlockPos3(15, 64, 2);
        BlockPos3 right = new BlockPos3(16, 64, 2);
        put(left, 2L);
        put(right, 3L);
        TargetRef oldLeft = resolve(left);
        service.ingestAuthoritativeContainerSync(oldLeft, Collections.singletonList(SlotSnapshot.empty(0)),
            Collections.emptyList());
        assertTrue(service.latestInventory(resolve(right), TelemetrySource.CONTAINER_SYNC).isPresent());
        put(right, 4L);
        assertFalse(service.latestInventory(resolve(right), TelemetrySource.CONTAINER_SYNC).isPresent());
        assertNotEquals(oldLeft, resolve(left));
        world.unloadChunk(OVERWORLD, 1, 0);
        service.notifyChunkUnloaded(OVERWORLD, 1, 0);
        assertFalse(service.resolveTarget(OVERWORLD, left, null).isPresent());
        assertFalse(service.evaluateSpatialAccess(oldLeft, AccessCapability.OPEN).allowed());
    }

    @Test
    void degradedTopologyPublishesOnlySampledBoundsAndResumesNextTick() {
        clock.autoAdvancePerMonotonicReadNanos = 3_000_000L;
        SparseTopologySnapshot first = service.latestTopology(OVERWORLD, pos, 2).get();
        assertTrue(first.degradedPartial());
        assertEquals(pos, first.minBound());
        assertEquals(pos, first.maxBound());
        assertEquals(BlockTopologyState.INTERACTABLE, first.stateAt(pos));
        clock.autoAdvancePerMonotonicReadNanos = 0;
        clock.advanceMs(50);
        SparseTopologySnapshot complete = service.latestTopology(OVERWORLD, pos, 2).get();
        assertFalse(complete.degradedPartial());
        assertTrue(first.degradedPartial());
        assertTrue(complete.stamp().version() > first.stamp().version());
        assertEquals(first.stamp().capturedAtMonotonicNanos(), complete.stamp().capturedAtMonotonicNanos());
    }
}
