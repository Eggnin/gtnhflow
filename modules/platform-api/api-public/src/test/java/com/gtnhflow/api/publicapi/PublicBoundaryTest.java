package com.gtnhflow.api.publicapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsReporter;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;

final class PublicBoundaryTest {

    private final SnapshotStamp stamp = new SnapshotStamp(
        new SessionId("session"), new DimensionId(0), TelemetrySource.CLIENT_WORLD, 1L, 2L, 3L);

    @Test
    void pluginDiagnosticsOnlyExposeEventSubmission() throws ReflectiveOperationException {
        Class<?> channel = FlowPluginContext.class.getMethod("diagnosticsSink").getReturnType();
        assertEquals(DiagnosticsReporter.class, channel);
        assertFalse(DiagnosticsSink.class.isAssignableFrom(channel));
        assertEquals(1, channel.getMethods().length);
        assertEquals(void.class, channel.getMethod("record", DiagnosticsEvent.class).getReturnType());
    }

    @Test
    void partialCaptureOnlyCoversItsPublishedCenter() {
        BlockPos3 center = new BlockPos3(-16, 63, 17);
        SparseTopologySnapshot snapshot = new SparseTopologySnapshot(stamp, center, center,
            Collections.singletonMap(center, BlockTopologyState.INTERACTABLE), Collections.emptySet(), true);
        assertTrue(snapshot.contains(center));
        assertEquals(BlockTopologyState.INTERACTABLE, snapshot.stateAt(center));
        for (BlockFace face : BlockFace.values()) {
            BlockPos3 adjacent = center.offset(face);
            assertFalse(snapshot.contains(adjacent));
            assertEquals(BlockTopologyState.OUT_OF_BOUNDS, snapshot.stateAt(adjacent));
        }
    }

    @Test
    void onlyMissingCellsInsideLoadedBoundsAreAir() {
        BlockPos3 min = new BlockPos3(-5, -2, -9);
        BlockPos3 max = new BlockPos3(8, 17, 3);
        BlockPos3 outside = max.offset(BlockFace.EAST);
        SparseTopologySnapshot snapshot = new SparseTopologySnapshot(stamp, min, max,
            Collections.singletonMap(outside, BlockTopologyState.SOLID), Collections.singleton(max), false);
        assertEquals(BlockTopologyState.AIR, snapshot.stateAt(min));
        assertEquals(BlockTopologyState.UNLOADED, snapshot.stateAt(max));
        assertEquals(BlockTopologyState.OUT_OF_BOUNDS, snapshot.stateAt(outside));
        assertEquals(BlockTopologyState.OUT_OF_BOUNDS, snapshot.stateAt(new BlockPos3(Integer.MIN_VALUE, 0, 0)));
        assertThrows(IllegalArgumentException.class,
            () -> new SparseTopologySnapshot(stamp, max, min, null, null, false));
    }
}
