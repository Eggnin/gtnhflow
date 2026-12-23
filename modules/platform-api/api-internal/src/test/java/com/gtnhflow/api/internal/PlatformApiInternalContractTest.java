package com.gtnhflow.api.internal;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;

final class PlatformApiInternalContractTest {

    @Test
    void actionPermitAndControlLeaseEnforceExpiryAndImmutability() {
        SessionId session = new SessionId("sess-1");
        DimensionId dim = new DimensionId(0);
        TargetRef target = new TargetRef(
            session,
            dim,
            new BlockPos3(0, 64, 0),
            null,
            1L,
            new ResourceKey("block", dim, "0,64,0"));

        Map<String, String> mutableParams = new HashMap<String, String>();
        mutableParams.put("slot", "3");

        ActionPermit permit = new ActionPermit(
            "permit-1",
            new ActionId("act-1"),
            session,
            new TaskId("task-1"),
            TaskGeneration.INITIAL,
            ActionKind.CONTAINER_CLICK,
            target,
            mutableParams,
            100L,
            200L);

        mutableParams.put("slot", "9");
        Assertions.assertEquals("3", permit.boundParameters().get("slot"));
        Assertions.assertFalse(permit.isExpiredAt(200L));
        Assertions.assertTrue(permit.isExpiredAt(201L));

        Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> new ActionPermit(
                "permit-bad",
                new ActionId("act-2"),
                session,
                new TaskId("task-1"),
                TaskGeneration.INITIAL,
                ActionKind.OPEN_CONTAINER,
                target,
                null,
                300L,
                200L));

        ControlLease lease = new ControlLease(
            "lease-1",
            session,
            new TaskId("task-1"),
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
