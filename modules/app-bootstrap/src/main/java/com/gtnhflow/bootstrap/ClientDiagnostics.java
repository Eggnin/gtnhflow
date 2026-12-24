package com.gtnhflow.bootstrap;

import java.util.Optional;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.FieldSnapshotCaptureController;
import com.gtnhflow.platform.motor.MotorPlayerController;

/** Connect the main-thread snapshot producers to the event stream before archive sealing. */
final class ClientDiagnostics implements DiagnosticsSink {

    private final Thread clientThread = Thread.currentThread();
    private final BlackBoxDiagnosticsSink sink;
    private final ClientPlatform.Clock clock;
    private final FieldSnapshotCaptureController capture;
    private ClientFieldSources sources;
    private SessionId session;
    private DimensionId dimension;
    private long sequence;
    private boolean sampling;

    ClientDiagnostics(BlackBoxDiagnosticsSink sink, ClientPlatform.Clock clock) {
        this.sink = sink;
        this.clock = clock;
        capture = new FieldSnapshotCaptureController(sink, clock);
    }

    void bind(WorldPerception world, MotorPlayerController player, Supplier<Optional<ContainerSessionId>> window) {
        sources = new ClientFieldSources(world, player, window);
    }

    @Override
    public void openWorldSession(SessionId sessionId, DimensionId dim, long epochMillis) {
        sink.openWorldSession(sessionId, dim, epochMillis);
        session = sessionId;
        dimension = dim;
    }

    /** The client may already expose the replacement player when old tasks receive cancellation. */
    void detachWorld() {
        SessionId previous = session;
        session = null;
        dimension = null;
        if (previous != null) capture.cancelSessionWork(previous);
    }

    @Override
    public void closeWorldSession(SessionId sessionId, String reason, long epochMillis) {
        if (sessionId.equals(session)) detachWorld();
        sink.closeWorldSession(sessionId, reason, epochMillis);
    }

    @Override
    public void record(DiagnosticsEvent event) {
        sink.record(event);
        if (Thread.currentThread() != clientThread || sampling
            || session == null
            || !FieldSnapshotCaptureController.triggersCapture(event)
            || !session.equals(
                event.sessionId()
                    .orElse(session))
            || !dimension.equals(
                event.dimensionId()
                    .orElse(dimension)))
            return;
        sample(() -> {
            SnapshotStamp stamp = new SnapshotStamp(
                session,
                dimension,
                TelemetrySource.CLIENT_WORLD,
                clock.monotonicNanos(),
                clock.clientTick(),
                ++sequence);
            sources.capture(capture, stamp, event);
        });
    }

    void tick() {
        if (Thread.currentThread() == clientThread && session != null && capture.hasPendingSupplements()) {
            sample(() -> capture.tickPendingWork(clock.clientTick()));
        }
    }

    private void sample(Runnable callback) {
        sampling = true;
        try {
            callback.run();
        } catch (RuntimeException | LinkageError failure) {
            // Keep the event and cleanup paths alive. Do not capture again or copy arbitrary exception text.
            sink.record(
                DiagnosticsEvent
                    .builder(
                        "capture-failure-" + ++sequence,
                        "app-bootstrap",
                        DiagCategory.DIAGNOSTICS_HEALTH,
                        DiagSeverity.WARN)
                    .epochMillis(clock.epochMillis())
                    .monotonicNanos(clock.monotonicNanos())
                    .clientTick(clock.clientTick())
                    .sessionId(session)
                    .dimensionId(dimension)
                    .reasonCode("FIELD_CAPTURE_FAILED")
                    .message(
                        "现场采样失败 " + failure.getClass()
                            .getName())
                    .build());
        } finally {
            sampling = false;
        }
    }

    @Override
    public void openTaskArchive(TaskId taskId, SessionId sessionId, String pluginId, String title, long epochMillis) {
        sink.openTaskArchive(taskId, sessionId, pluginId, title, epochMillis);
    }

    @Override
    public void markTaskUnresolvedFault(TaskId taskId, boolean unresolved) {
        sink.markTaskUnresolvedFault(taskId, unresolved);
    }

    @Override
    public void closeTaskArchive(TaskId taskId, TaskState state, String code, String summary, long epochMillis) {
        sink.closeTaskArchive(taskId, state, code, summary, epochMillis);
    }

    @Override
    public void submitSnapshot(FieldSnapshotRequest snapshot) {
        sink.submitSnapshot(snapshot);
    }

    @Override
    public DiagnosticsHealthSnapshot health() {
        return sink.health();
    }

    @Override
    public boolean reserveBudget(ActionId actionId, int events) {
        return sink.reserveBudget(actionId, events);
    }

    @Override
    public void releaseUnusedReservation(ActionId actionId) {
        sink.releaseUnusedReservation(actionId);
    }

    @Override
    public Optional<String> activeLogDirectoryPath() {
        return sink.activeLogDirectoryPath();
    }

    @Override
    public Optional<String> taskArchiveDirectoryPath(TaskId taskId) {
        return sink.taskArchiveDirectoryPath(taskId);
    }
}
