package com.gtnhflow.platform.perception;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.TelemetryHookDecision;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.probe.ProbeCompletionEvent;
import com.gtnhflow.api.internal.probe.ProbeCompletionListener;
import com.gtnhflow.api.internal.probe.ProbeCompletionState;
import com.gtnhflow.api.internal.probe.ProbeDispatchResult;
import com.gtnhflow.api.internal.probe.ProbeQuotaDecision;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.EvidenceState;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;

/**
 * P02 acceptance tests: WAILA single-flight serial active probing, rate/cooldown/distance/timeout
 * limits, crosshair passive reuse, HUD overwrite suppression for non-crosshair replies, session
 * transition discard window, WailaX/Y/Z + WailaID dual verification, and strict epistemic field
 * semantics (docs/ACCEPTANCE.md P02, specs/platform-perception.md §2).
 */
final class PerceptionP02WailaActiveProbeTest {

    @Test
    void singleFlightSerialProbeEnforcesLimitsDistanceRateWindowAndTimeout() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        PerceptionTestHarness.RecordingDiagnosticsSink diag = new PerceptionTestHarness.RecordingDiagnosticsSink();
        PerceptionConfig config = PerceptionConfig.builder()
            .globalProbeCooldownMs(200L)
            .targetProbeCooldownMs(1_000L)
            .probeMaxDistanceBlocks(16.0D)
            .probeTimeoutMs(500L)
            .sessionDiscardWindowMs(300L)
            .maxProbesPerWindow(2)
            .probeRateWindowMs(5_000L)
            .build();

        WorldPerceptionService perception = new WorldPerceptionService(config, clock, world, null, diag);
        List<ProbeCompletionEvent> completions = new ArrayList<ProbeCompletionEvent>();
        perception.setCompletionListener(new ProbeCompletionListener() {

            @Override
            public void onProbeCompleted(ProbeCompletionEvent event) {
                completions.add(event);
            }
        });

        SessionId session = new SessionId("sess-p02-limits");
        perception.onSessionStarted(session, PerceptionTestHarness.OVERWORLD, clock.epochMillis());
        // Advance past initial session discard window.
        clock.advanceMs(400L);

        BlockPos3 posA = new BlockPos3(5, 64, 0);
        BlockPos3 posB = new BlockPos3(7, 64, 0);
        BlockPos3 posFar = new BlockPos3(30, 64, 0);
        world.playerPos = new BlockPos3(0, 64, 0);
        world.crosshairPos = new BlockPos3(0, 63, 0); // Looking at floor, not targets.

        world.putBlock(PerceptionTestHarness.OVERWORLD, gtSingleblock(posA, 10L));
        world.putBlock(PerceptionTestHarness.OVERWORLD, gtSingleblock(posB, 11L));
        world.putBlock(PerceptionTestHarness.OVERWORLD, gtSingleblock(posFar, 12L));

        TargetRef refA = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, posA, null).orElseThrow(AssertionError::new);
        TargetRef refB = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, posB, null).orElseThrow(AssertionError::new);
        TargetRef refFar = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, posFar, null).orElseThrow(AssertionError::new);

        // 1. Distance limit blocks far target.
        ProbeQuotaDecision farQuota = perception.evaluateProbeQuota(refFar, clock.monotonicNanos());
        Assertions.assertFalse(farQuota.allowed());
        Assertions.assertEquals("PROBE_DISTANCE_EXCEEDED", farQuota.reasonCode());

        // 2. Dispatch probe A -> PENDING, exactly 1 WAILA packet sent.
        ActionPermit permitA1 = PerceptionTestHarness.probePermit("tok-a1", "act-a1", session, refA, clock.monotonicNanos());
        ProbeDispatchResult resA1 = perception.dispatchProbe(permitA1);
        Assertions.assertEquals(ActionOutcomeState.PENDING, resA1.state());
        Assertions.assertEquals(1, world.sentWailaRequests.size());
        Assertions.assertTrue(perception.hasInFlightProbe());

        // 3. Single-flight serial: while A is in flight, B is blocked with PROBE_IN_FLIGHT.
        ProbeQuotaDecision bWhileBusy = perception.evaluateProbeQuota(refB, clock.monotonicNanos());
        Assertions.assertFalse(bWhileBusy.allowed());
        Assertions.assertEquals("PROBE_IN_FLIGHT", bWhileBusy.reasonCode());

        // 4. Timeout after 500ms frees single-flight slot and fires TIMED_OUT event.
        clock.advanceMs(500L);
        perception.onClientTick(clock.monotonicNanos());
        Assertions.assertFalse(perception.hasInFlightProbe());
        Assertions.assertEquals(1, completions.size());
        Assertions.assertEquals(ProbeCompletionState.TIMED_OUT, completions.get(0).state());

        // 5. Per-target cooldown still blocks A (500ms < 1000ms), while B is allowed (500ms >= 200ms global).
        ProbeQuotaDecision aCooldown = perception.evaluateProbeQuota(refA, clock.monotonicNanos());
        Assertions.assertFalse(aCooldown.allowed());
        Assertions.assertEquals("PROBE_LIMIT", aCooldown.reasonCode());

        ActionPermit permitB1 = PerceptionTestHarness.probePermit("tok-b1", "act-b1", session, refB, clock.monotonicNanos());
        ProbeDispatchResult resB1 = perception.dispatchProbe(permitB1);
        Assertions.assertEquals(ActionOutcomeState.PENDING, resB1.state());
        Assertions.assertEquals(2, world.sentWailaRequests.size());

        // Complete B1 with valid reply.
        clock.advanceMs(50L);
        Map<String, String> okFields = new LinkedHashMap<String, String>();
        okFields.put("isActiveSingleBlock", "true");
        okFields.put("isAllowedToWorkSingleBlock", "true");
        perception.onTelemetryPacketReceived(
            PerceptionTestHarness.wailaPacket(posB, "BaseMetaTileEntity", okFields, clock.monotonicNanos()));
        Assertions.assertFalse(perception.hasInFlightProbe());

        // 6. Sliding window rate limit (maxProbesPerWindow = 2): 3rd probe within 5000ms MUST be blocked & logged!
        clock.advanceMs(1_000L);
        ProbeQuotaDecision rateLimited = perception.evaluateProbeQuota(refA, clock.monotonicNanos());
        Assertions.assertFalse(rateLimited.allowed());
        Assertions.assertEquals("PROBE_LIMIT", rateLimited.reasonCode());

        ActionPermit permitA2 = PerceptionTestHarness.probePermit("tok-a2", "act-a2", session, refA, clock.monotonicNanos());
        ProbeDispatchResult blockedDispatch = perception.dispatchProbe(permitA2);
        Assertions.assertEquals(ActionOutcomeState.NOT_SENT, blockedDispatch.state());
        Assertions.assertEquals("PROBE_LIMIT", blockedDispatch.reasonCode());
        Assertions.assertEquals(2, world.sentWailaRequests.size(), "Rate-limited probe must NOT send a packet");
        Assertions.assertTrue(diag.hasReasonCode("PROBE_LIMIT"), "Rate-limit rejection must be logged");
    }

    @Test
    void crosshairReusePreservesHudWhileNonCrosshairActiveProbeSuppressesHudOverwrite() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        PerceptionConfig config = PerceptionConfig.builder()
            .sessionDiscardWindowMs(100L)
            .globalProbeCooldownMs(50L)
            .targetProbeCooldownMs(50L)
            .build();
        WorldPerceptionService perception = new WorldPerceptionService(config, clock, world, null, null);
        List<ProbeCompletionEvent> completions = new ArrayList<ProbeCompletionEvent>();
        perception.setCompletionListener(new ProbeCompletionListener() {

            @Override
            public void onProbeCompleted(ProbeCompletionEvent event) {
                completions.add(event);
            }
        });

        SessionId session = new SessionId("sess-p02-hud");
        perception.onSessionStarted(session, PerceptionTestHarness.OVERWORLD, clock.epochMillis());
        clock.advanceMs(200L);

        BlockPos3 lookedBlock = new BlockPos3(2, 64, 0);
        BlockPos3 remoteMachine = new BlockPos3(6, 64, 0);
        world.playerPos = new BlockPos3(0, 64, 0);
        world.crosshairPos = lookedBlock;
        world.putBlock(PerceptionTestHarness.OVERWORLD, gtSingleblock(lookedBlock, 20L));
        world.putBlock(PerceptionTestHarness.OVERWORLD, gtSingleblock(remoteMachine, 21L));

        TargetRef lookedRef = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, lookedBlock, null).orElseThrow(AssertionError::new);
        TargetRef remoteRef = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, remoteMachine, null).orElseThrow(AssertionError::new);

        // 1. Target matches player crosshair -> passive reuse (no active packet!) & PASS_THROUGH HUD.
        ProbeQuotaDecision passiveQuota = perception.evaluateProbeQuota(lookedRef, clock.monotonicNanos());
        Assertions.assertTrue(passiveQuota.allowed());
        Assertions.assertTrue(passiveQuota.passiveCrosshairMatch());

        Map<String, String> passiveFields = new LinkedHashMap<String, String>();
        passiveFields.put("isActiveSingleBlock", "false");
        passiveFields.put("isAllowedToWorkSingleBlock", "true");
        TelemetryHookDecision passiveDecision = perception.onTelemetryPacketReceived(
            PerceptionTestHarness.wailaPacket(lookedBlock, "BaseMetaTileEntity", passiveFields, clock.monotonicNanos()));
        Assertions.assertEquals(TelemetryHookDecision.PASS_THROUGH, passiveDecision);
        Assertions.assertEquals(0, world.sentWailaRequests.size());
        Assertions.assertTrue(perception.latestTelemetry(lookedRef).isPresent());

        // 2. Active probe for non-crosshair machine -> reply MUST suppress HUD overwrite!
        ActionPermit remotePermit = PerceptionTestHarness.probePermit("tok-r1", "act-r1", session, remoteRef, clock.monotonicNanos());
        Assertions.assertEquals(ActionOutcomeState.PENDING, perception.dispatchProbe(remotePermit).state());
        Assertions.assertEquals(1, world.sentWailaRequests.size());

        clock.advanceMs(30L);
        Map<String, String> remoteFields = new LinkedHashMap<String, String>();
        remoteFields.put("isActiveSingleBlock", "true");
        remoteFields.put("isAllowedToWorkSingleBlock", "true");
        remoteFields.put("progressSingleBlock", "40");
        remoteFields.put("maxProgressSingleBlock", "100");
        TelemetryHookDecision nonCrosshairDecision = perception.onTelemetryPacketReceived(
            PerceptionTestHarness.wailaPacket(remoteMachine, "BaseMetaTileEntity", remoteFields, clock.monotonicNanos()));
        Assertions.assertEquals(
            TelemetryHookDecision.SUPPRESS_HUD_UPDATE,
            nonCrosshairDecision,
            "Active probe reply for non-crosshair target MUST suppress WAILA HUD overwrite");
        Assertions.assertEquals(1, completions.size());
        Assertions.assertEquals(ProbeCompletionState.COMPLETED_FRESH, completions.get(0).state());

        // 3. Player switches crosshair onto remoteMachine while another active probe is in flight -> PASS_THROUGH!
        clock.advanceMs(100L);
        ActionPermit remotePermit2 = PerceptionTestHarness.probePermit("tok-r2", "act-r2", session, remoteRef, clock.monotonicNanos());
        Assertions.assertEquals(ActionOutcomeState.PENDING, perception.dispatchProbe(remotePermit2).state());
        world.crosshairPos = remoteMachine; // Player now looks directly at remoteMachine!
        clock.advanceMs(20L);
        TelemetryHookDecision switchedCrosshairDecision = perception.onTelemetryPacketReceived(
            PerceptionTestHarness.wailaPacket(remoteMachine, "BaseMetaTileEntity", remoteFields, clock.monotonicNanos()));
        Assertions.assertEquals(
            TelemetryHookDecision.PASS_THROUGH,
            switchedCrosshairDecision,
            "When player switches crosshair onto probed block, preserve vanilla WAILA HUD");
    }

    @Test
    void dimensionSwitchDiscardWindowAndDualVerificationPreventCrossDimensionPollution() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        PerceptionTestHarness.RecordingDiagnosticsSink diag = new PerceptionTestHarness.RecordingDiagnosticsSink();
        PerceptionConfig config = PerceptionConfig.builder()
            .sessionDiscardWindowMs(500L)
            .build();
        WorldPerceptionService perception = new WorldPerceptionService(config, clock, world, null, diag);
        List<ProbeCompletionEvent> completions = new ArrayList<ProbeCompletionEvent>();
        perception.setCompletionListener(new ProbeCompletionListener() {

            @Override
            public void onProbeCompleted(ProbeCompletionEvent event) {
                completions.add(event);
            }
        });

        SessionId overworldSess = new SessionId("sess-overworld");
        perception.onSessionStarted(overworldSess, PerceptionTestHarness.OVERWORLD, clock.epochMillis());
        clock.advanceMs(600L);

        BlockPos3 sharedCoord = new BlockPos3(3, 64, 3);
        world.putBlock(PerceptionTestHarness.OVERWORLD, gtSingleblock(sharedCoord, 50L));
        TargetRef overworldRef = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, sharedCoord, null)
            .orElseThrow(AssertionError::new);

        ActionPermit permit = PerceptionTestHarness.probePermit("tok-dim", "act-dim", overworldSess, overworldRef, clock.monotonicNanos());
        Assertions.assertEquals(ActionOutcomeState.PENDING, perception.dispatchProbe(permit).state());

        // Switch dimension to Nether -> in-flight probe cancelled & discard window active!
        SessionId netherSess = new SessionId("sess-nether");
        world.putBlock(
            PerceptionTestHarness.NETHER,
            PhysicalBlockInfo.builder(sharedCoord)
                .blockRegistryName("minecraft:chest")
                .tileTypeId("Chest")
                .instanceToken(99L)
                .category(PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());
        perception.onSessionInvalidated(overworldSess, "DIMENSION_CHANGE", clock.epochMillis());
        perception.onSessionStarted(netherSess, PerceptionTestHarness.NETHER, clock.epochMillis());

        Assertions.assertFalse(perception.hasInFlightProbe());
        Assertions.assertTrue(perception.isInProbeDiscardWindow());
        Assertions.assertEquals(1, completions.size());
        Assertions.assertEquals(ProbeCompletionState.CANCELLED_SESSION_CHANGED, completions.get(0).state());

        TargetRef netherChestRef = perception.resolveTarget(PerceptionTestHarness.NETHER, sharedCoord, null)
            .orElseThrow(AssertionError::new);

        // 1. Lingering Overworld packet arrives inside discard window -> silently discarded!
        clock.advanceMs(100L);
        Map<String, String> overworldFields = new LinkedHashMap<String, String>();
        overworldFields.put("isActiveSingleBlock", "true");
        TelemetryHookDecision discardRes = perception.onTelemetryPacketReceived(
            PerceptionTestHarness.wailaPacket(sharedCoord, "Chest", overworldFields, clock.monotonicNanos()));
        Assertions.assertEquals(TelemetryHookDecision.PASS_THROUGH, discardRes);
        Assertions.assertFalse(perception.latestTelemetry(netherChestRef).isPresent());
        Assertions.assertTrue(diag.hasReasonCode("WAILA_PACKET_DISCARDED_WINDOW"));

        // 2. After discard window expires, packet with mismatched WailaID ("BaseMetaTileEntity" vs live "Chest") MUST be rejected!
        clock.advanceMs(600L);
        Assertions.assertFalse(perception.isInProbeDiscardWindow());
        perception.onTelemetryPacketReceived(
            PerceptionTestHarness.wailaPacket(sharedCoord, "BaseMetaTileEntity", overworldFields, clock.monotonicNanos()));
        Assertions.assertFalse(
            perception.latestTelemetry(netherChestRef).isPresent(),
            "Dual verification MUST reject packet whose WailaID mismatches live TileEntity");
        Assertions.assertTrue(diag.hasReasonCode("WAILA_PACKET_TILE_MISMATCH"));

        // 3. Packet targeting an unloaded chunk MUST be rejected!
        BlockPos3 unloadedPos = new BlockPos3(500, 64, 500);
        perception.onTelemetryPacketReceived(
            PerceptionTestHarness.wailaPacket(unloadedPos, "BaseMetaTileEntity", overworldFields, clock.monotonicNanos()));
        Assertions.assertTrue(diag.hasReasonCode("WAILA_PACKET_UNLOADED_CHUNK"));
    }

    @Test
    void gtEnergyKeysAreExactLongsWithConflictChecksAndTemperatureKeepsItsOwnMeaning() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        WorldPerceptionService service = new WorldPerceptionService(
            PerceptionConfig.builder().sessionDiscardWindowMs(0).build(), clock, world, null, null);
        service.onSessionStarted(new SessionId("gt-fields"), PerceptionTestHarness.OVERWORLD, clock.epochMillis());
        BlockPos3 pos = new BlockPos3(3, 64, 4);
        world.putBlock(PerceptionTestHarness.OVERWORLD, gtSingleblock(pos, 1L));
        TargetRef target = service.resolveTarget(PerceptionTestHarness.OVERWORLD, pos, null).get();
        Map<String, String> data = new LinkedHashMap<>();
        data.put("EU", "9");
        data.put("maxEu", "99");
        data.put("temperature", "450");
        service.onTelemetryPacketReceived(PerceptionTestHarness.wailaPacket(
            pos, "BaseMetaTileEntity", data, clock.monotonicNanos()));
        TargetTelemetrySnapshot initial = service.latestTelemetry(target).get();
        Assertions.assertEquals(EvidenceState.UNKNOWN, initial.energyStored().state());
        Assertions.assertEquals(EvidenceState.UNKNOWN, initial.energyCapacity().state());
        Assertions.assertEquals("450", initial.attributes().get("temperature").value().get());
        Assertions.assertFalse(initial.attributes().containsKey("boilerTemperature"));

        data.put("Eu", "9007199254740993");
        data.put("MaxEu", Long.toString(Long.MAX_VALUE));
        service.onTelemetryPacketReceived(PerceptionTestHarness.wailaPacket(
            pos, "BaseMetaTileEntity", data, clock.monotonicNanos()));
        TargetTelemetrySnapshot exact = service.latestTelemetry(target).get();
        Assertions.assertEquals(9_007_199_254_740_993L, exact.energyStored().value().get().longValue());
        Assertions.assertEquals(Long.MAX_VALUE, exact.energyCapacity().value().get().longValue());

        data.put("mStoredEnergy", "10");
        data.put("energyCapacity", "20");
        service.onTelemetryPacketReceived(PerceptionTestHarness.wailaPacket(
            pos, "BaseMetaTileEntity", data, clock.monotonicNanos()));
        TargetTelemetrySnapshot conflict = service.latestTelemetry(target).get();
        Assertions.assertEquals(EvidenceState.CONFLICTING, conflict.energyStored().state());
        Assertions.assertEquals(EvidenceState.CONFLICTING, conflict.energyCapacity().state());
    }

    @Test
    void wailaParserEnforcesStrictEpistemicSemanticsForDisabledStutteringAndMissingMultiblockFields() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        PerceptionConfig config = PerceptionConfig.builder().sessionDiscardWindowMs(0L).build();
        WorldPerceptionService perception = new WorldPerceptionService(config, clock, world, null, null);

        perception.onSessionStarted(new SessionId("sess-p02-epistemic"), PerceptionTestHarness.OVERWORLD, clock.epochMillis());

        // Multiblock controller with missing incompleteStructure & hasProblems -> MUST stay UNKNOWN!
        BlockPos3 multiPos = new BlockPos3(4, 64, 4);
        world.putBlock(
            PerceptionTestHarness.OVERWORLD,
            PhysicalBlockInfo.builder(multiPos)
                .blockRegistryName("gregtech:gt.blockmachines")
                .tileTypeId("BaseMetaTileEntity")
                .instanceToken(601L)
                .category(PhysicalBlockInfo.ContainerCategory.GT_MULTIBLOCK)
                .topologyState(BlockTopologyState.INTERACTABLE)
                .build());
        TargetRef multiRef = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, multiPos, null)
            .orElseThrow(AssertionError::new);

        Map<String, String> partialMulti = new LinkedHashMap<String, String>();
        partialMulti.put("mWorks", "true"); // The serialized GT flag is inverted.
        perception.onTelemetryPacketReceived(
            PerceptionTestHarness.wailaPacket(multiPos, "BaseMetaTileEntity", partialMulti, clock.monotonicNanos()));

        TargetTelemetrySnapshot multiSnap = perception.latestTelemetry(multiRef).orElseThrow(AssertionError::new);
        Assertions.assertEquals(TelemetrySource.WAILA_TELEMETRY, multiSnap.stamp().telemetrySource());
        Assertions.assertEquals(Boolean.FALSE, multiSnap.allowedToWork().value().orElse(null));
        Assertions.assertEquals("DISABLED", multiSnap.attributes().get("machineState").value().orElse(""));
        Assertions.assertEquals(
            EvidenceState.UNKNOWN,
            multiSnap.attributes().get("disabledCause").state(),
            "isAllowedToWork=false must NOT fabricate soft-mallet cause");
        Assertions.assertEquals(
            EvidenceState.UNKNOWN,
            multiSnap.attributes().get("incompleteStructure").state(),
            "Missing incompleteStructure on multiblock must remain UNKNOWN, never inferred false");
        Assertions.assertEquals(
            EvidenceState.UNKNOWN,
            multiSnap.attributes().get("hasProblems").state(),
            "Missing hasProblems on multiblock must remain UNKNOWN");

        // Singleblock stuttering with blocked vent vs insufficient energy vs unknown cause
        BlockPos3 singlePos = new BlockPos3(8, 64, 4);
        world.putBlock(PerceptionTestHarness.OVERWORLD, gtSingleblock(singlePos, 602L));
        TargetRef singleRef = perception.resolveTarget(PerceptionTestHarness.OVERWORLD, singlePos, null)
            .orElseThrow(AssertionError::new);

        Map<String, String> ventBlocked = new LinkedHashMap<String, String>();
        ventBlocked.put("stutteringSingleBlock", "true");
        ventBlocked.put("blockedSteamVentSingleBlock", "true");
        perception.onTelemetryPacketReceived(
            PerceptionTestHarness.wailaPacket(singlePos, "BaseMetaTileEntity", ventBlocked, clock.monotonicNanos()));
        TargetTelemetrySnapshot snapVent = perception.latestTelemetry(singleRef).orElseThrow(AssertionError::new);
        Assertions.assertEquals("STEAM_VENT_BLOCKED", snapVent.attributes().get("stutteringCause").value().orElse(""));

        Map<String, String> unknownStutter = new LinkedHashMap<String, String>();
        unknownStutter.put("stutteringSingleBlock", "true");
        clock.advanceMs(50L);
        perception.onTelemetryPacketReceived(
            PerceptionTestHarness.wailaPacket(singlePos, "BaseMetaTileEntity", unknownStutter, clock.monotonicNanos()));
        TargetTelemetrySnapshot snapUnknown = perception.latestTelemetry(singleRef).orElseThrow(AssertionError::new);
        Assertions.assertEquals(
            EvidenceState.UNKNOWN,
            snapUnknown.attributes().get("stutteringCause").state(),
            "Stuttering without vent/energy proof must stay UNKNOWN");
    }

    @Test
    void sameHostMachineReplacementInvalidatesTelemetryWithoutBlockEvent() {
        PerceptionTestHarness.MutableClock clock = new PerceptionTestHarness.MutableClock();
        PerceptionTestHarness.FakeWorldProbeAccess world = new PerceptionTestHarness.FakeWorldProbeAccess();
        WorldPerceptionService service = new WorldPerceptionService(
            PerceptionConfig.builder().sessionDiscardWindowMs(0L).build(), clock, world, null, null);
        service.onSessionStarted(new SessionId("machine-change"), PerceptionTestHarness.OVERWORLD, clock.epochMillis());
        BlockPos3 pos = new BlockPos3(5, 64, 4);
        world.putBlock(PerceptionTestHarness.OVERWORLD, gtSingleblock(pos, 101L));
        TargetRef old = service.resolveTarget(PerceptionTestHarness.OVERWORLD, pos, null).get();
        service.onTelemetryPacketReceived(PerceptionTestHarness.wailaPacket(
            pos, "BaseMetaTileEntity", Collections.singletonMap("Eu", "21"), clock.monotonicNanos()));
        Assertions.assertTrue(service.latestTelemetry(old).isPresent());
        world.putBlock(PerceptionTestHarness.OVERWORLD, gtSingleblock(pos, 102L));
        Assertions.assertFalse(service.latestTelemetry(old).isPresent());
        TargetRef current = service.resolveTarget(PerceptionTestHarness.OVERWORLD, pos, null).get();
        Assertions.assertNotEquals(old.instanceVersion(), current.instanceVersion());
        Assertions.assertFalse(service.latestTelemetry(current).isPresent());
    }

    private static PhysicalBlockInfo gtSingleblock(BlockPos3 pos, long token) {
        return PhysicalBlockInfo.builder(pos)
            .blockRegistryName("gregtech:gt.blockmachines")
            .tileTypeId("BaseMetaTileEntity")
            .instanceToken(token)
            .category(PhysicalBlockInfo.ContainerCategory.GT_SINGLEBLOCK)
            .topologyState(BlockTopologyState.INTERACTABLE)
            .build();
    }
}
