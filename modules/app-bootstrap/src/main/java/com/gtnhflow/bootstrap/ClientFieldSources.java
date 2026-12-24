package com.gtnhflow.bootstrap;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.OpenWindowFieldState;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.platform.diagnostics.FieldSnapshotCaptureController;
import com.gtnhflow.platform.diagnostics.FieldSnapshotCaptureController.CoreFieldEvidence;
import com.gtnhflow.platform.motor.MotorPlayerController;

/** Connect passive, client-thread data suppliers. None of these observations is a server receipt. */
final class ClientFieldSources {

    private static final Pattern POSITION = Pattern.compile("\\((-?\\d{1,10}), (-?\\d{1,10}), (-?\\d{1,10})\\)");

    private final WorldPerception world;
    private final MotorPlayerController player;
    private final Supplier<Optional<ContainerSessionId>> activeWindow;

    ClientFieldSources(WorldPerception world, MotorPlayerController player,
        Supplier<Optional<ContainerSessionId>> window) {
        this.world = world;
        this.player = player;
        activeWindow = window;
    }

    void capture(FieldSnapshotCaptureController controller, SnapshotStamp stamp, DiagnosticsEvent event) {
        if (!current(stamp)) return;
        TargetRef target = observedTarget(stamp, event);
        BlockPos3 center = target == null ? world.playerPosition()
            .orElse(null) : target.position();
        String reason = event.category() == DiagCategory.GATE_REJECT || event.category() == DiagCategory.UNCAUGHT_ERROR
            ? event.category()
                .name()
            : event.reasonCode();
        TaskId task = event.taskId()
            .orElse(null);
        controller.captureField(
            "field-" + stamp.version(),
            stamp,
            reason,
            task,
            target,
            () -> core(stamp, target, task),
            center == null ? 0 : 1,
            ignored -> topology(stamp, target, center, controller.captureRadiusBlocks()));
    }

    private boolean current(SnapshotStamp stamp) {
        return stamp.sessionId()
            .equals(world.currentSessionId())
            && stamp.dimensionId()
                .equals(world.currentDimensionId());
    }

    private TargetRef observedTarget(SnapshotStamp stamp, DiagnosticsEvent event) {
        // A runtime rejection provides a coordinate hint only. Resolve the current instance independently.
        // In particular, never associate a stale request with a replacement at the same position.
        if (event.category() != DiagCategory.GATE_REJECT || !"platform-runtime".equals(event.moduleName())
            || !event.sessionId()
                .isPresent()
            || !event.dimensionId()
                .isPresent()
            || "TARGET_CHANGED".equals(event.reasonCode())
            || "REQUEST_CHANGED".equals(event.reasonCode())
            || "SESSION_STALE".equals(event.reasonCode())) return null;
        Matcher position = POSITION.matcher(
            event.details()
                .getOrDefault("targetPos", ""));
        if (!position.matches()) return null;
        BlockPos3 pos = new BlockPos3(
            Integer.parseInt(position.group(1)),
            Integer.parseInt(position.group(2)),
            Integer.parseInt(position.group(3)));
        return world.resolveTarget(stamp.dimensionId(), pos, null)
            .orElse(null);
    }

    private CoreFieldEvidence core(SnapshotStamp stamp, TargetRef target, TaskId task) {
        List<TargetTelemetrySnapshot> telemetry = Collections.emptyList();
        if (target != null && world.evaluateSpatialAccess(target, AccessCapability.VIEW)
            .allowed()) {
            telemetry = world.latestTelemetry(target)
                .map(Collections::singletonList)
                .orElse(Collections.emptyList());
        }
        return new CoreFieldEvidence(
            player.capturePlayerFieldState(stamp.dimensionId())
                .orElse(null),
            window(stamp, task),
            telemetry,
            world.knownInventories(stamp.dimensionId()));
    }

    private OpenWindowFieldState window(SnapshotStamp stamp, TaskId task) {
        int id = player.currentOpenWindowId();
        if (id <= 0) return null;
        ContainerSessionId owner = activeWindow.get()
            .filter(
                window -> window.windowId() == id && window.taskId()
                    .equals(task)
                    && stamp.sessionId()
                        .equals(
                            window.targetRef()
                                .sessionId())
                    && stamp.dimensionId()
                        .equals(
                            window.targetRef()
                                .dimensionId()))
            .orElse(null);
        if (owner == null) return null;
        TargetRef ref = owner.targetRef();
        if (!world.resolveTarget(
            stamp.dimensionId(),
            ref.position(),
            ref.endpointId()
                .orElse(null))
            .filter(ref::equals)
            .isPresent()
            || !world.evaluateSpatialAccess(ref, AccessCapability.VIEW)
                .allowed())
            return null;
        return new OpenWindowFieldState(owner, id, player.currentOpenContainerType(), player.readContainerSlots(id));
    }

    private SparseTopologySnapshot topology(SnapshotStamp stamp, TargetRef target, BlockPos3 center, int radius) {
        if (!current(stamp)) return null;
        if (target != null && !world.resolveTarget(stamp.dimensionId(), center, null)
            .filter(target::equals)
            .isPresent()) {
            return null;
        }
        return world.latestTopology(stamp.dimensionId(), center, radius)
            .orElse(null);
    }
}
