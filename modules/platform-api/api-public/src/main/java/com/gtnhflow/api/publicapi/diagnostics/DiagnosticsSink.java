package com.gtnhflow.api.publicapi.diagnostics;

import java.util.Optional;

import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Two-tier asynchronous black-box diagnostics sink contract implemented by
 * {@code platform-diagnostics} (specs/platform-diagnostics.md).
 *
 * <p>Implementations MUST NEVER perform synchronous disk IO or compression on the client main
 * thread, MUST NOT collect credentials or chat content, and MUST NEVER block emergency stop or
 * input release on failure.
 */
public interface DiagnosticsSink {

    void openWorldSession(SessionId sessionId, DimensionId dimensionId, long epochMillis);

    void closeWorldSession(SessionId sessionId, String reason, long epochMillis);

    void openTaskArchive(TaskId taskId, SessionId sessionId, String pluginId, String title, long epochMillis);

    void closeTaskArchive(
        TaskId taskId,
        TaskState terminalState,
        String rootCauseCode,
        String summaryText,
        long epochMillis);

    void record(DiagnosticsEvent event);

    void submitSnapshot(FieldSnapshotRequest snapshot);

    DiagnosticsHealthSnapshot health();

    boolean reserveBudget(ActionId actionId, int estimatedEvents);

    void releaseUnusedReservation(ActionId actionId);

    /**
     * Local filesystem path string of the current world-session or root log directory for UI
     * quick-toolbar inspection ({@code U02}). Uses {@code String} rather than {@code java.nio.file.Path}
     * to keep {@code platform-api} strictly IO-free.
     */
    Optional<String> activeLogDirectoryPath();

    /**
     * Local filesystem path string of a specific task's archive directory ({@code sessions/<time>_<TaskId>/}).
     */
    Optional<String> taskArchiveDirectoryPath(TaskId taskId);
}
