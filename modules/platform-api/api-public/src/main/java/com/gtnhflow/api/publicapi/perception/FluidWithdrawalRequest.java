package com.gtnhflow.api.publicapi.perception;

import java.util.Objects;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;

/** A single source, exact fluid identity and positive volume in millibuckets. */
public final class FluidWithdrawalRequest {

    private final TargetRef target;
    private final SnapshotStamp stamp;
    private final FluidKey fluid;
    private final long amount;
    private final int carrierSlot;

    public FluidWithdrawalRequest(TargetRef target, SnapshotStamp stamp, FluidKey fluid, long amountMb) {
        this(target, stamp, fluid, amountMb, -1);
    }

    public FluidWithdrawalRequest(TargetRef target, SnapshotStamp stamp, FluidKey fluid, long amountMb,
        int carrierSlot) {
        if (carrierSlot < -1 || carrierSlot > 8) throw new IllegalArgumentException("无效的快捷栏位置");
        this.carrierSlot = carrierSlot;
        this.target = Objects.requireNonNull(target);
        this.stamp = Objects.requireNonNull(stamp);
        this.fluid = Objects.requireNonNull(fluid);
        this.amount = amountMb;
        if (!target.sessionId()
            .equals(stamp.sessionId())
            || !target.dimensionId()
                .equals(stamp.dimensionId())
            || amountMb <= 0L) throw new IllegalArgumentException("流体选择或数量无效");
    }

    public TargetRef targetRef() {
        return target;
    }

    public SnapshotStamp stamp() {
        return stamp;
    }

    public FluidKey fluidKey() {
        return fluid;
    }

    public long amountMb() {
        return amount;
    }

    public int carrierSlot() {
        return carrierSlot;
    }

    public boolean matches(ContainerInventorySnapshot snapshot, long now, long maxAgeMs) {
        if (stamp.telemetrySource() != TelemetrySource.CLIENT_WORLD || snapshot == null
            || !target.equals(snapshot.targetRef())
            || !stamp.equals(snapshot.stamp())
            || maxAgeMs <= 0
            || now < stamp.capturedAtMonotonicNanos()
            || now - stamp.capturedAtMonotonicNanos() < 0
            || stamp.freshnessMs(now) > maxAgeMs) return false;
        for (FluidSlotSnapshot slot : snapshot.fluidSlots()) {
            if (fluid.equals(
                slot.fluidKey()
                    .orElse(null))
                && slot.amountMb() >= amount) return true;
        }
        return false;
    }
}
