package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.SpatialAccessDecision;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.platform.ui.ConsoleModel.State;

/** Only read published evidence. A visible row grants no interaction authority. */
final class ConsoleSources {
    private ConsoleSources() {}

    static List<ContainerInventorySnapshot> inventories(WorldPerception world, State s) {
        List<ContainerInventorySnapshot> result = new ArrayList<>();
        for (ContainerInventorySnapshot snapshot : world.knownInventories(s.dimension)) {
            TargetRef ref = snapshot.targetRef();
            if (!s.session.equals(ref.sessionId()) || !s.dimension.equals(ref.dimensionId())
                || !s.session.equals(snapshot.stamp().sessionId()) || !s.dimension.equals(snapshot.stamp().dimensionId())
                || snapshot.stamp().telemetrySource() == TelemetrySource.FINDIT_HINT) continue;
            SpatialAccessDecision decision = world.evaluateSpatialAccess(ref, AccessCapability.VIEW);
            if (decision != null && decision.allowed() && decision.capability() == AccessCapability.VIEW) {
                result.add(snapshot);
            }
        }
        return result;
    }

    static List<BlockPos3> devices(State s) {
        SparseTopologySnapshot snapshot = s.topology;
        BlockPos3 center = s.player;
        if (snapshot == null || center == null || !snapshot.stamp().sessionId().equals(s.session)
            || !snapshot.stamp().dimensionId().equals(s.dimension)) return Collections.emptyList();
        int radius = ConsoleModel.RADIUS;
        List<BlockPos3> rows = new ArrayList<>();
        snapshot.nonAirCells().forEach((p, type) -> {
            if (type != BlockTopologyState.INTERACTABLE || snapshot.stateAt(p) == BlockTopologyState.UNLOADED) return;
            if (p.x() < snapshot.minBound().x() || p.x() > snapshot.maxBound().x()
                || p.y() < snapshot.minBound().y() || p.y() > snapshot.maxBound().y()
                || p.z() < snapshot.minBound().z() || p.z() > snapshot.maxBound().z()) return;
            if (Math.abs((long) p.x() - center.x()) <= radius && Math.abs((long) p.z() - center.z()) <= radius
                && Math.abs((long) p.y() - center.y()) <= radius) rows.add(p);
        });
        rows.sort(Comparator.comparingLong(center::distanceSquaredTo)
            .thenComparingInt(BlockPos3::y).thenComparingInt(BlockPos3::x).thenComparingInt(BlockPos3::z));
        return rows;
    }
}
