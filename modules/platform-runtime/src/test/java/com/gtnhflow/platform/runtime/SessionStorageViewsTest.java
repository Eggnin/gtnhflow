package com.gtnhflow.platform.runtime;

import static com.gtnhflow.platform.runtime.RuntimeTestHarness.OVERWORLD;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;

final class SessionStorageViewsTest {

    private final RuntimeTestHarness h = new RuntimeTestHarness();
    private final SessionStorageViews views = h.runtime.storageViews();
    private final BlockPos3 pos = new BlockPos3(1, 64, 1);
    private final ResourceKey key = new ResourceKey("block", OVERWORLD, "shared");
    private final TargetRef block = h.registerTarget(pos, 1L, key);

    @Test
    void grantListIsAnImmutableSessionSnapshotAndGivesNoPermission() {
        views.change(block, true);
        java.util.List<TargetRef> snapshot = views.grantedTargets();
        assertTrue(snapshot.contains(block));
        assertFalse(views.withdrawalAllowed(block));
        assertFalse(views.windowAllowed(block));
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
        h.startWorldSession(RuntimeTestHarness.DEFAULT_WORLD, OVERWORLD);
        assertTrue(views.grantedTargets().isEmpty());
        assertTrue(snapshot.contains(block));
    }

    @Test
    void grantMatchesOnlyTheExactBlockInstance() {
        views.change(block, true);
        TargetRef copy = new TargetRef(h.activeSession, OVERWORLD, pos, null, 1L, key);
        assertTrue(views.hasPosition(pos));
        assertTrue(views.contains(copy));
        assertFalse(views.contains(new TargetRef(h.activeSession, OVERWORLD, pos, null, 2L, key)));
        assertFalse(views.contains(new TargetRef(h.activeSession, OVERWORLD, pos, null, 1L,
            new ResourceKey("block", OVERWORLD, "other"))));
        TargetRef neighbor = new TargetRef(h.activeSession, OVERWORLD, new BlockPos3(2, 64, 1), null, 1L, key);
        assertFalse(views.contains(neighbor));
        views.change(neighbor, true);
        views.change(copy, false);
        assertFalse(views.contains(block));
        assertFalse(views.hasPosition(pos));
        assertTrue(views.contains(neighbor));
    }

    @Test
    void rejectsEndpointsAndMismatchedDimensions() {
        DimensionId other = new DimensionId(1);
        reject(new TargetRef(h.activeSession, OVERWORLD, pos, "side", 1L, key));
        ResourceKey foreign = new ResourceKey("block", other, "shared");
        reject(new TargetRef(h.activeSession, other, pos, null, 1L, foreign));
        reject(new TargetRef(h.activeSession, OVERWORLD, pos, null, 1L, foreign));
        assertTrue(h.diagnostics.events.stream().anyMatch(e -> "SESSION_VIEW_INVALID_TARGET".equals(e.reasonCode())));
    }

    @Test
    void revokeBeforeMotorCleanupAndPreventRegrantDuringTransition() {
        views.change(block, true);
        h.motor.onReleaseHook = () -> {
            assertFalse(views.hasPosition(pos));
            assertFalse(views.contains(block));
            reject(block);
        };
        h.startWorldSession(RuntimeTestHarness.DEFAULT_WORLD, OVERWORLD);
        reject(block);
        TargetRef current = h.registerTarget(pos, 1L, key);
        assertFalse(views.contains(current));
        views.change(current, true);
        assertTrue(views.contains(current));
        h.runtime.sessionManager().endSession("leave");
        reject(current);
    }

    private void reject(TargetRef ref) {
        views.change(ref, true);
        assertFalse(views.contains(ref));
    }
}
