package com.gtnhflow.platform.runtime;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.HotbarState;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ConservativeStockSummary;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.SpatialAccessDecision;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;

/** A query object has no lifecycle, probe or hook interfaces. Never expose the backing service. */
final class PerceptionView implements WorldPerception {

    private final Thread owner = Thread.currentThread();
    private BooleanSupplier active;
    private WorldPerception source;

    PerceptionView(WorldPerception source, BooleanSupplier active) {
        this.source = source;
        this.active = active;
    }

    void revoke() {
        source = null;
        active = null;
    }

    private WorldPerception checked() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("感知查询只能在客户端主线程执行");
        }
        if (source == null || !active.getAsBoolean()) {
            throw new IllegalStateException("感知视图已失效");
        }
        return source;
    }

    @Override
    public SessionId currentSessionId() {
        return checked().currentSessionId();
    }

    @Override
    public DimensionId currentDimensionId() {
        return checked().currentDimensionId();
    }

    @Override
    public Optional<BlockPos3> playerPosition() {
        return checked().playerPosition();
    }

    @Override
    public Optional<TargetRef> resolveTarget(DimensionId dim, BlockPos3 pos, String endpoint) {
        return checked().resolveTarget(dim, pos, endpoint);
    }

    @Override
    public Optional<ResourceKey> canonicalResourceKey(DimensionId dim, BlockPos3 pos) {
        return checked().canonicalResourceKey(dim, pos);
    }

    @Override
    public Optional<TargetTelemetrySnapshot> latestTelemetry(TargetRef target) {
        return checked().latestTelemetry(target);
    }

    @Override
    public Optional<ContainerInventorySnapshot> latestInventory(TargetRef target, TelemetrySource trust) {
        return checked().latestInventory(target, trust);
    }

    @Override
    public List<ContainerInventorySnapshot> knownInventories(DimensionId dim) {
        return checked().knownInventories(dim);
    }

    @Override public Optional<StoragePort> storagePort(TargetRef target) { return checked().storagePort(target); }
    @Override public Optional<TargetRef> heldStorageTarget() { return checked().heldStorageTarget(); }
    @Override public Optional<HotbarState> hotbar() { return checked().hotbar(); }
    @Override public Optional<CarrierFill> selectedCarrier(FluidKey fluid) { return checked().selectedCarrier(fluid); }
    @Override public Optional<CarrierFill> carrierAt(FluidKey fluid, int slot) { return checked().carrierAt(fluid,slot); }

    @Override
    public List<StorageWithdrawalRequest> windowWithdrawalCandidates(ItemKey item, long quantity, long maxAgeMs) {
        return checked().windowWithdrawalCandidates(item, quantity, maxAgeMs);
    }

    @Override
    public OptionalInt emptyBackpackSlot(ContainerSessionId window) {
        return checked().emptyBackpackSlot(window);
    }

    @Override public int cursorStackLimit(ContainerSessionId window, ItemKey item) {
        return checked().cursorStackLimit(window, item);
    }

    @Override
    public ConservativeStockSummary summarizeConservativeStock(DimensionId dim, TelemetrySource trust, long maxAgeMs) {
        return checked().summarizeConservativeStock(dim, trust, maxAgeMs);
    }

    @Override
    public Optional<SparseTopologySnapshot> latestTopology(DimensionId dim, BlockPos3 center, int radius) {
        return checked().latestTopology(dim, center, radius);
    }

    @Override
    public SpatialAccessDecision evaluateSpatialAccess(TargetRef target, AccessCapability capability) {
        return checked().evaluateSpatialAccess(target, capability);
    }

    @Override
    public boolean isAdapterAvailable(String adapterId) {
        return checked().isAdapterAvailable(adapterId);
    }
}
