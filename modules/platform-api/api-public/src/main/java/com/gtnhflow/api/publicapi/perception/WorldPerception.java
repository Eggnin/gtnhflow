package com.gtnhflow.api.publicapi.perception;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.TelemetrySource;

/**
 * Read-only world perception contract exposed to all platform modules and plugins.
 *
 * <p>Implementations publish deeply immutable snapshots on the client main thread and MUST NOT
 * mutate world state, click containers, or trigger uncontrolled active probes.
 */
public interface WorldPerception {

    SessionId currentSessionId();

    DimensionId currentDimensionId();

    Optional<BlockPos3> playerPosition();

    Optional<TargetRef> resolveTarget(DimensionId dimensionId, BlockPos3 position, String endpointId);

    Optional<ResourceKey> canonicalResourceKey(DimensionId dimensionId, BlockPos3 position);

    Optional<TargetTelemetrySnapshot> latestTelemetry(TargetRef targetRef);

    Optional<ContainerInventorySnapshot> latestInventory(TargetRef targetRef, TelemetrySource minimumTrustSource);

    List<ContainerInventorySnapshot> knownInventories(DimensionId dimensionId);

    /**
     * Summarizes cached evidence meeting the source and freshness requirements. Implementations
     * must filter by {@link AccessCapability#VIEW} before aggregation. Counts grant no permission
     * to open or withdraw. Providers without this capability contribute no stock.
     */
    default ConservativeStockSummary summarizeConservativeStock(
        DimensionId dimensionId,
        TelemetrySource minimumTrustSource,
        long maxFreshnessMs) {
        return new ConservativeStockSummary(
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptySet(),
            Collections.emptySet(), Collections.emptySet(), 0);
    }

    Optional<SparseTopologySnapshot> latestTopology(DimensionId dimensionId, BlockPos3 center, int radius);

    SpatialAccessDecision evaluateSpatialAccess(TargetRef targetRef, AccessCapability capability);

    boolean isAdapterAvailable(String adapterId);
}
