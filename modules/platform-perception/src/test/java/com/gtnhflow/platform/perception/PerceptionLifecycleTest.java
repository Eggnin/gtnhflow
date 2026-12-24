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
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.EvidenceState;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.perception.ConservativeStockSummary;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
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
        PerceptionTestHarness.allowView(service);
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
    void firstStoredPassiveReplyReportsOnlyTheSnapshotVersionOncePerSession() throws Exception {
        world.crosshairPos = pos;
        receive(PerceptionTestHarness.wailaPacket(pos, "Wrong", null, clock.monotonicNanos()));
        service.onClientTick(clock.monotonicNanos());
        assertFalse(diag.hasReasonCode("WAILA_PASSIVE_VERIFIED"));
        assertEquals(TelemetryHookDecision.PASS_THROUGH, receive(PerceptionTestHarness.wailaPacket(
            pos, "Chest", Collections.singletonMap("customName", "private-text"), clock.monotonicNanos())));
        assertFalse(diag.hasReasonCode("WAILA_PASSIVE_VERIFIED"));
        service.onClientTick(clock.monotonicNanos());
        DiagnosticsEvent first = diag.events.get(diag.events.size() - 1);
        assertEquals("WAILA_PASSIVE_VERIFIED", first.reasonCode());
        assertEquals("platform-perception", first.moduleName());
        assertEquals(DiagCategory.PERCEPTION_EVENT, first.category());
        assertEquals(session, first.sessionId().get());
        assertEquals(OVERWORLD, first.dimensionId().get());
        assertEquals(Collections.singletonMap("snapshotVersion",
            String.valueOf(service.latestTelemetry(target).get().stamp().version())), first.details());
        assertFalse(first.message().contains("private-text"));
        assertEquals(EvidenceState.UNKNOWN, service.latestTelemetry(target).get().allowedToWork().state());
        service.onTelemetryPacketReceived(packet());
        receive(packet());
        SessionId next = new SessionId("session-b");
        service.onSessionStarted(next, OVERWORLD, clock.epochMillis());
        receive(packet());
        clock.advanceMs(1100);
        service.onClientTick(clock.monotonicNanos());
        assertEquals(1L, diag.events.stream().filter(e -> "WAILA_PASSIVE_VERIFIED".equals(e.reasonCode())).count());
        service.onTelemetryPacketReceived(packet());
        assertEquals(2L, diag.events.stream().filter(e -> "WAILA_PASSIVE_VERIFIED".equals(e.reasonCode())).count());
        assertEquals(next, diag.events.get(diag.events.size() - 1).sessionId().get());
        assertTrue(world.sentWailaRequests.isEmpty());
    }

    @Test
    void rejectedActiveReplyPreservesHudDecisionAndOriginalTimeout() {
        EvidenceTierStore store = new EvidenceTierStore(clock, world, new PhysicalContainerResolver(world));
        store.onSessionStarted(session, OVERWORLD);
        WailaActiveProbeController controller = new WailaActiveProbeController(
            PerceptionConfig.defaults(), clock, world, store, diag);
        controller.invalidateForSessionChange(session, OVERWORLD);
        controller.setCompletionListener(completions::add);
        clock.advanceMs(1000);
        TargetRef current = store.resolveTarget(OVERWORLD, pos, null).get();
        ActionPermit request = PerceptionTestHarness.probePermit("token", "active", session, current, clock.monotonicNanos());
        assertEquals(ActionOutcomeState.PENDING, controller.dispatchProbe(request).state());
        TelemetryPacketPayload delayed = packet();
        clock.advanceMs(50);
        SnapshotStamp newer = new SnapshotStamp(session, OVERWORLD, TelemetrySource.WAILA_TELEMETRY,
            clock.monotonicNanos(), clock.clientTick(), store.nextSnapshotVersion());
        assertTrue(store.recordWailaTelemetry(WailaTelemetryParser.parse(
            current, newer, world.inspectBlock(OVERWORLD, pos).get(), packet())));

        assertEquals(TelemetryHookDecision.SUPPRESS_HUD_UPDATE, controller.onTelemetryPacketReceived(delayed));
        assertTrue(diag.hasReasonCode("WAILA_PACKET_STALE"));
        assertFalse(diag.hasReasonCode("WAILA_PASSIVE_VERIFIED"));
        assertTrue(completions.isEmpty());
        assertTrue(controller.hasInFlightProbe());
        assertEquals(newer, store.latestTelemetry(current).get().stamp());
        clock.advanceMs(PerceptionConfig.DEFAULT_PROBE_TIMEOUT_MS - 50);
        controller.onClientTick(clock.monotonicNanos());
        assertFalse(controller.hasInFlightProbe());
        assertEquals(1, completions.size());
        assertEquals(ProbeCompletionState.TIMED_OUT, completions.get(0).state());
        assertEquals(1, world.sentWailaRequests.size());
    }

    @Test
    void olderPassivePacketRejectedByStoreCannotCountAsVerified() {
        TelemetryPacketPayload older = packet();
        clock.advanceMs(1);
        assertEquals(ActionOutcomeState.PENDING, service.dispatchProbe(permit("active")).state());
        assertEquals(TelemetryHookDecision.SUPPRESS_HUD_UPDATE, service.onTelemetryPacketReceived(packet()));
        service.onTelemetryPacketReceived(older);
        assertTrue(diag.hasReasonCode("WAILA_PACKET_STALE"));
        assertFalse(diag.hasReasonCode("WAILA_PASSIVE_VERIFIED"));
    }

    @Test
    void sharedHudRequiresAVerifiedPassivePacketOnTheClientThreadInEverySession() throws Exception {
        world.independentReplyChannel = false;
        assertEquals("WAILA_HOOK_UNVERIFIED", service.evaluateProbeQuota(target, clock.monotonicNanos()).reasonCode());
        assertEquals(ActionOutcomeState.NOT_SENT, service.dispatchProbe(permit("blocked")).state());
        assertTrue(world.sentWailaRequests.isEmpty());
        assertTrue(diag.hasReasonCode("WAILA_HOOK_UNVERIFIED"));

        world.crosshairPos = pos;
        assertTrue(service.evaluateProbeQuota(target, clock.monotonicNanos()).passiveCrosshairMatch());
        receive(PerceptionTestHarness.wailaPacket(pos, "Wrong", null, clock.monotonicNanos()));
        service.onClientTick(clock.monotonicNanos());
        world.crosshairPos = null;
        assertFalse(service.evaluateProbeQuota(target, clock.monotonicNanos()).allowed());

        world.crosshairPos = pos;
        assertEquals(TelemetryHookDecision.PASS_THROUGH, receive(packet()));
        world.crosshairPos = null;
        assertFalse(service.evaluateProbeQuota(target, clock.monotonicNanos()).allowed());
        service.onClientTick(clock.monotonicNanos());
        world.crosshairPos = new BlockPos3(0, 63, 1);
        assertEquals(ActionOutcomeState.PENDING, service.dispatchProbe(permit("confirmed")).state());
        assertEquals(TelemetryHookDecision.SUPPRESS_HUD_UPDATE, receive(packet()));
        assertEquals(1, world.sentWailaRequests.size());

        service.onSessionStarted(new SessionId("session-b"), OVERWORLD, clock.epochMillis());
        receive(packet()); // inside the new session's discard window
        clock.advanceMs(1100);
        service.onClientTick(clock.monotonicNanos());
        assertEquals("WAILA_HOOK_UNVERIFIED", service.evaluateProbeQuota(resolve(pos), clock.monotonicNanos()).reasonCode());
    }

    @Test
    void queuedPassiveRepliesCannotMigrateToReplacementTilesOrUnlockActiveRequests() throws Exception {
        world.independentReplyChannel = false;
        receive(packet());
        service.notifyBlockChanged(OVERWORLD, pos);
        put(pos, 2L);
        service.onClientTick(clock.monotonicNanos());
        TargetRef replacement = resolve(pos);
        assertFalse(service.latestTelemetry(replacement).isPresent());
        assertFalse(service.evaluateProbeQuota(replacement, clock.monotonicNanos()).allowed());

        clock.advanceMs(50);
        receive(packet());
        service.notifyChunkUnloaded(OVERWORLD, 0, 0);
        service.onClientTick(clock.monotonicNanos());
        assertFalse(service.latestTelemetry(resolve(pos)).isPresent());
        clock.advanceMs(50);
        receive(packet());
        put(pos, 3L); // no block event, replacement first observed at verification
        service.onClientTick(clock.monotonicNanos());
        assertFalse(service.latestTelemetry(resolve(pos)).isPresent());
        assertTrue(diag.hasReasonCode("WAILA_PACKET_STALE"));
        assertFalse(diag.hasReasonCode("WAILA_PASSIVE_VERIFIED"));
    }

    @Test
    void callbacksDeliveredAfterMutationCannotAttachToPreviouslyUnseenBlocks() throws Exception {
        world.independentReplyChannel = false;
        BlockPos3 other = new BlockPos3(-4, 64, 5);
        put(other, 9L);
        TelemetryPacketPayload before = PerceptionTestHarness.wailaPacket(
            other, "Chest", null, clock.monotonicNanos());
        clock.advanceMs(1);
        service.notifyBlockChanged(OVERWORLD, other);
        put(other, 10L);
        receive(before);
        service.onClientTick(clock.monotonicNanos());
        assertFalse(service.latestTelemetry(resolve(other)).isPresent());
        assertFalse(service.evaluateProbeQuota(target, clock.monotonicNanos()).allowed());

        clock.advanceMs(1);
        TelemetryPacketPayload previousChunk = PerceptionTestHarness.wailaPacket(
            other, "Chest", null, clock.monotonicNanos());
        TelemetryPacketPayload unrelated = packet();
        clock.advanceMs(1);
        service.notifyChunkUnloaded(OVERWORLD, -1, 0);
        service.notifyBlockChanged(OVERWORLD, pos.offset(0, 1, 0));
        receive(previousChunk);
        receive(unrelated);
        service.onClientTick(clock.monotonicNanos());
        assertFalse(service.latestTelemetry(resolve(other)).isPresent());
        assertTrue(service.latestTelemetry(target).isPresent());
        assertTrue(service.evaluateProbeQuota(target, clock.monotonicNanos()).allowed());
    }

    @Test
    void changeTrackingRetainsAnEvictedReplacementButResetsAtSessionBoundary() {
        RecentWorldChanges changes = new RecentWorldChanges();
        changes.blockChanged(pos, 10L);
        for (int i = 1; i <= 6000; i++) {
            changes.blockChanged(pos.offset(i * 16, 0, 0), i + 10L);
        }
        assertTrue(changes.changedSince(pos, 9L));
        assertFalse(changes.changedSince(pos, 7000L));
        changes.clear();
        assertFalse(changes.changedSince(pos, 9L));
    }

    @Test
    void passiveRefreshWhileBusyCannotDisplaceTheOriginalProbe() throws Exception {
        service.dispatchProbe(permit("a"));
        BlockPos3 other = pos.offset(3, 0, 0);
        put(other, 4L);
        TargetRef lookedAt = resolve(other);
        world.crosshairPos = other;
        assertTrue(service.evaluateProbeQuota(lookedAt, clock.monotonicNanos()).passiveCrosshairMatch());
        ActionPermit second = PerceptionTestHarness.probePermit("tok-b", "b", session, lookedAt, clock.monotonicNanos());
        assertEquals(ActionOutcomeState.NOT_SENT, service.dispatchProbe(second).state());
        receive(PerceptionTestHarness.wailaPacket(other, "Chest", null, clock.monotonicNanos()));
        receive(packet());
        service.onClientTick(clock.monotonicNanos());
        assertTrue(service.latestTelemetry(lookedAt).isPresent());
        assertEquals(1, world.sentWailaRequests.size());
        assertEquals(1, completions.size());
        assertEquals(target, completions.get(0).targetRef());
    }

    @Test
    void staleOrFuturePacketsCannotEnableProbingOrProduceFreshEvidence() throws Exception {
        world.independentReplyChannel = false;
        receive(packet());
        clock.advanceMs(PerceptionConfig.DEFAULT_PROBE_TIMEOUT_MS);
        service.onClientTick(clock.monotonicNanos());
        assertFalse(service.latestTelemetry(target).isPresent());
        service.onTelemetryPacketReceived(PerceptionTestHarness.wailaPacket(
            pos, "Chest", null, clock.monotonicNanos() + 1L));
        assertFalse(service.latestTelemetry(target).isPresent());
        assertFalse(service.evaluateProbeQuota(target, clock.monotonicNanos()).allowed());
        assertFalse(diag.hasReasonCode("WAILA_PASSIVE_VERIFIED"));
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
        assertFalse(diag.hasReasonCode("WAILA_PASSIVE_VERIFIED"));
    }

    @Test
    void missingCrosshairNeverSuppressesThePlayersHudOnEitherThread() throws Exception {
        service.dispatchProbe(permit("a"));
        world.crosshairPos = null;
        service.onClientTick(clock.monotonicNanos());
        assertEquals(TelemetryHookDecision.PASS_THROUGH, receive(packet()));
        service.onClientTick(clock.monotonicNanos());
        clock.advanceMs(1100);
        assertEquals(ActionOutcomeState.PENDING, service.dispatchProbe(permit("b")).state());
        assertEquals(TelemetryHookDecision.PASS_THROUGH, service.onTelemetryPacketReceived(packet()));
        assertEquals(2, completions.size());
    }

    @Test
    void packetQueuedBeforeDeadlineButVerifiedAfterItDoesNotWakeTheStep() throws Exception {
        service.dispatchProbe(permit("a"));
        clock.advanceMs(PerceptionConfig.DEFAULT_PROBE_TIMEOUT_MS - 1);
        receive(packet());
        clock.advanceMs(1);
        service.onClientTick(clock.monotonicNanos());
        assertEquals(1, completions.size());
        assertEquals(ProbeCompletionState.TIMED_OUT, completions.get(0).state());
        assertFalse(service.latestTelemetry(target).isPresent());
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
    void expiredInventoryDoesNotMaskAllowedFreshEstimatesOrPromoteTheirTrust() {
        ItemKey item = new ItemKey("minecraft:stone", 0);
        service.ingestAuthoritativeContainerSync(target, Collections.singletonList(SlotSnapshot.occupied(0, item, 9)),
            Collections.emptyList());
        clock.advanceMs(200);
        service.ingestHoloInventoryCache(OVERWORLD, pos, Collections.singletonList(SlotSnapshot.occupied(0, item, 5)),
            Collections.emptyList());
        assertEquals(9L, service.summarizeConservativeStock(OVERWORLD, TelemetrySource.HOLO_CACHE, 500).safeItemCount(item));
        assertEquals(5L, service.summarizeConservativeStock(OVERWORLD, TelemetrySource.HOLO_CACHE, 100).safeItemCount(item));
        assertEquals(0L, service.summarizeConservativeStock(OVERWORLD, TelemetrySource.CONTAINER_SYNC, 100).safeItemCount(item));
        assertEquals(200L, service.latestInventory(target, TelemetrySource.CONTAINER_SYNC).get().stamp()
            .freshnessMs(clock.monotonicNanos()));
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
    void unobservedPartnerEventsInvalidateTrustedSlotsEvenIfTheTileTokenIsReused() {
        BlockPos3 left = new BlockPos3(15, 64, 2);
        BlockPos3 right = new BlockPos3(16, 64, 2);
        put(left, 2L);
        put(right, 3L);
        TargetRef first = resolve(left);
        service.ingestAuthoritativeContainerSync(first, Collections.singletonList(SlotSnapshot.empty(0)),
            Collections.emptyList());
        service.notifyChunkUnloaded(OVERWORLD, 1, 0);
        TargetRef second = resolve(left);
        assertNotEquals(first, second);
        assertFalse(service.latestInventory(second, TelemetrySource.CONTAINER_SYNC).isPresent());
        service.notifyBlockChanged(OVERWORLD, right);
        assertNotEquals(second, resolve(left));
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

    @Test
    void temporaryViewRequiresBothLiveHalvesAndCannotOverrideADeny() {
        service.setSpatialAccessPolicy(SpatialAccessPolicy.empty());
        java.util.Set<TargetRef> grants = new java.util.HashSet<>();
        service.bindStorageViews(grants::contains, (ref, allow) -> {
            if (allow) grants.add(ref);
            else grants.remove(ref);
        }, cell -> grants.stream().anyMatch(ref -> ref.position().equals(cell)));
        BlockPos3 right = new BlockPos3(5, 64, 2);
        put(right, 2L);
        TargetRef leftRef = resolve(pos);
        TargetRef rightRef = resolve(right);
        service.changeStorageView(leftRef, true);
        assertFalse(service.maySampleInventory(OVERWORLD, pos, null));
        service.changeStorageView(rightRef, true);
        assertTrue(service.maySampleInventory(OVERWORLD, pos, null));
        assertFalse(service.maySampleInventory(OVERWORLD, pos, "cover"));
        ItemKey item = new ItemKey("test:key", 1);
        service.ingestHoloInventoryCache(OVERWORLD, pos, Collections.singletonList(SlotSnapshot.occupied(0, item, 4)),
            Collections.emptyList());
        assertEquals(4, service.summarizeConservativeStock(OVERWORLD, TelemetrySource.HOLO_CACHE, 100).safeItemCount(item));
        service.setSpatialAccessPolicy(new SpatialAccessPolicy(Collections.singletonList(new SpatialAccessRule(
            "protected", OVERWORLD, SpatialAccessRule.RuleEffect.DENY, right, right, null, EnumSet.of(AccessCapability.VIEW)))));
        assertFalse(service.maySampleInventory(OVERWORLD, pos, null));
        assertTrue(service.knownInventories(OVERWORLD).isEmpty());
        assertEquals(0, service.summarizeConservativeStock(OVERWORLD, TelemetrySource.HOLO_CACHE, 100).safeItemCount(item));
        service.setSpatialAccessPolicy(SpatialAccessPolicy.empty());
        put(right, 3L);
        assertFalse(service.maySampleInventory(OVERWORLD, pos, null));
        service.changeStorageView(rightRef, true);
        assertFalse(service.maySampleInventory(OVERWORLD, right, null));
    }

    @Test
    void unchangedPollDoesNotRefreshAgeAndUnknownProxiesNeverSumItemsOrFluidCapacity() {
        ItemKey item = new ItemKey("test:key", 2);
        FluidKey water = new FluidKey("water");
        for (int x : new int[]{7, 9}) {
            BlockPos3 proxy = new BlockPos3(x, 64, 2);
            world.putBlock(OVERWORLD, PhysicalBlockInfo.builder(proxy).instanceToken(x)
                .category(PhysicalBlockInfo.ContainerCategory.OTHER_CONTAINER).build());
            service.ingestClientWorldInventory(OVERWORLD, proxy, null,
                Collections.singletonList(SlotSnapshot.occupied(0, item, x)),
                Collections.singletonList(FluidSlotSnapshot.occupied(0, water, x, 1000)));
        }
        ConservativeStockSummary stock =
            service.summarizeConservativeStock(OVERWORLD, TelemetrySource.CLIENT_WORLD, 100);
        assertEquals(9, stock.safeItemCount(item));
        assertEquals(9, stock.safeFluidAmountMb(water));
        assertTrue(stock.unprovenOverlapItems().contains(item));
        assertTrue(stock.unprovenOverlapFluids().contains(water));
        clock.advanceMs(200);
        service.ingestClientWorldInventory(OVERWORLD, new BlockPos3(9, 64, 2), null,
            Collections.singletonList(SlotSnapshot.occupied(0, item, 9)),
            Collections.singletonList(FluidSlotSnapshot.occupied(0, water, 9, 1000)));
        assertEquals(0, service.summarizeConservativeStock(OVERWORLD, TelemetrySource.CLIENT_WORLD, 100).safeItemCount(item));
    }
}
