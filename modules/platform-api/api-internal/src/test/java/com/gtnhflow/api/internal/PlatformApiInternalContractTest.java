package com.gtnhflow.api.internal;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.ContainerWindowHook;
import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.api.internal.hook.WindowItemCounts;
import com.gtnhflow.api.internal.motor.ControlLeaseReport;
import com.gtnhflow.api.internal.motor.ControlLeaseState;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.probe.ProbeCompletionEvent;
import com.gtnhflow.api.internal.probe.ProbeCompletionState;
import com.gtnhflow.api.internal.probe.ProbeQuotaDecision;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.FaceObstructionState;

final class PlatformApiInternalContractTest {

    @Test
    void windowCountsPreserveUnknownEmptyAndZeroAfterSourceChanges() {
        int[] source = { -2, -1, 0, Integer.MAX_VALUE };
        WindowItemCounts counts = new WindowItemCounts(source);
        source[0] = 12;
        Assertions.assertEquals(4, counts.size());
        Assertions.assertEquals(WindowItemCounts.UNKNOWN, counts.countAt(0));
        Assertions.assertEquals(WindowItemCounts.EMPTY, counts.countAt(1));
        Assertions.assertEquals(0, counts.countAt(2));
        Assertions.assertEquals(Integer.MAX_VALUE, counts.countAt(3));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new WindowItemCounts(new int[] { 0, -3 }));
        Assertions.assertThrows(NullPointerException.class, () -> new WindowItemCounts(null));
    }

    @Test
    void passiveObservationsDoNotTriggerLegacyWindowCallbacks() {
        ContainerWindowHook hook = new ContainerWindowHook() {
            @Override
            public ContainerHookDecision onWindowOpen(ContainerWindowEvent event) {
                throw new AssertionError("Observation requested a window decision");
            }

            @Override
            public void onWindowClosed(int windowId, long closedAtMonotonicNanos) {
                Assertions.fail("Observation closed a window");
            }

            @Override
            public void onTransactionConfirmed(int windowId, short actionNumber, boolean accepted, long receivedAt) {
                Assertions.fail("Observation confirmed a transaction");
            }
        };
        hook.onBlockUseObserved(new BlockPos3(1, 70, 2), 1, 10L);
        hook.onWindowIdObserved(3, 0, 1, 11L);
        hook.onWindowItemsObserved(3, new WindowItemCounts(new int[] { 1 }), 12L);
        hook.onWindowClickObserved(3, 0, 0, 1, (short) 4, 13L);
        hook.onSlotUpdateObserved(3, 0, WindowItemCounts.EMPTY, 14L);
    }

    @Test
    void actionPermitAndControlLeaseEnforceModeExpiryAndImmutability() {
        SessionId session = new SessionId("sess-1");
        DimensionId dim = new DimensionId(0);
        TargetRef target = new TargetRef(
            session,
            dim,
            new BlockPos3(0, 64, 0),
            null,
            1L,
            new ResourceKey("block", dim, "0,64,0"));
        TaskId taskId = new TaskId("task-1");
        ContainerSessionId containerSession = new ContainerSessionId(taskId, target, 2, 1L);

        Map<String, String> mutableParams = new HashMap<String, String>();
        mutableParams.put("slot", "3");

        ActionPermit permit = new ActionPermit(
            "permit-1",
            new ActionId("act-1"),
            session,
            taskId,
            TaskGeneration.INITIAL,
            ActionKind.CONTAINER_CLICK,
            target,
            containerSession,
            mutableParams,
            100L,
            200L);

        mutableParams.put("slot", "9");
        Assertions.assertEquals("3", permit.boundParameters().get("slot"));
        Assertions.assertEquals(containerSession, permit.containerSessionId().get());
        Assertions.assertFalse(permit.isExpiredAt(200L));
        Assertions.assertTrue(permit.isExpiredAt(201L));

        // Continuous ActionKind rejected for ActionPermit
        Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> new ActionPermit(
                "permit-wrong-mode",
                new ActionId("act-2"),
                session,
                taskId,
                TaskGeneration.INITIAL,
                ActionKind.MOVE_TO_TARGET,
                target,
                null,
                null,
                100L,
                200L));

        // Atomic ActionKind rejected for ControlLease
        Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> new ControlLease(
                "lease-wrong-mode",
                session,
                taskId,
                TaskGeneration.INITIAL,
                ActionKind.OPEN_CONTAINER,
                target,
                10,
                100L,
                500L,
                null));

        ControlLease lease = new ControlLease(
            "lease-1",
            session,
            taskId,
            TaskGeneration.INITIAL,
            ActionKind.MOVE_TO_TARGET,
            target,
            20,
            100L,
            500L,
            mutableParams);
        Assertions.assertEquals(20, lease.maxDurationTicks());
        Assertions.assertTrue(lease.isExpiredAt(501L));
    }

    @Test
    void controlLeaseReportAndProbeCompletionEventValidateContracts() {
        SessionId session = new SessionId("sess-1");
        DimensionId dim = new DimensionId(0);
        BlockPos3 pos = new BlockPos3(5, 70, 5);
        TargetRef target = new TargetRef(session, dim, pos, null, 1L, new ResourceKey("block", dim, "5,70,5"));

        Map<BlockFace, FaceObstructionState> faces = new EnumMap<BlockFace, FaceObstructionState>(BlockFace.class);
        faces.put(BlockFace.UP, FaceObstructionState.BLOCKED);
        ControlLeaseReport leaseReport = new ControlLeaseReport(
            "lease-1",
            new TaskId("task-1"),
            TaskGeneration.INITIAL,
            ActionKind.MOVE_TO_TARGET,
            ControlLeaseState.BLOCKED,
            "NAV_HIGH_ALTITUDE",
            "Target is 6 blocks above floor",
            new BlockPos3(0, 64, 0),
            new BlockPos3(4, 64, 5),
            new BlockPos3(4, 64, 5),
            Integer.valueOf(6),
            faces,
            900L);
        faces.put(BlockFace.UP, FaceObstructionState.CLEAR);
        Assertions.assertEquals(FaceObstructionState.BLOCKED, leaseReport.faceObstructions().get(BlockFace.UP));
        Assertions.assertEquals(Integer.valueOf(6), leaseReport.heightDelta().get());

        ProbeQuotaDecision quota = new ProbeQuotaDecision(true, true, false, "OK", "", null);
        Assertions.assertTrue(quota.adapterAvailable());
        Assertions.assertFalse(quota.passiveCrosshairMatch());

        // COMPLETED_FRESH without snapshot must fail
        Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> new ProbeCompletionEvent(
                new ActionId("probe-1"),
                session,
                target,
                ProbeCompletionState.COMPLETED_FRESH,
                "OK",
                "",
                null,
                1000L));

        ProbeCompletionEvent timeoutEvent = new ProbeCompletionEvent(
            new ActionId("probe-2"),
            session,
            target,
            ProbeCompletionState.TIMED_OUT,
            "PROBE_TIMEOUT",
            "No WAILA reply",
            null,
            2000L);
        Assertions.assertEquals(ProbeCompletionState.TIMED_OUT, timeoutEvent.state());
    }

    @Test
    void telemetryPacketPayloadDefensivelyCopiesExtractedFields() {
        Map<String, String> fields = new HashMap<String, String>();
        fields.put("isAllowedToWork", "true");

        TelemetryPacketPayload payload = new TelemetryPacketPayload(10, 65, -4, "gt.blockmachines", fields, 1234L);
        fields.put("isAllowedToWork", "false");

        Assertions.assertEquals("true", payload.extractedFields().get("isAllowedToWork"));
        Assertions.assertThrows(
            UnsupportedOperationException.class,
            () -> payload.extractedFields().put("x", "y"));
    }
}
