package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.gtnhflow.api.publicapi.diagnostics.*;
import com.gtnhflow.api.publicapi.id.*;
import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.task.TaskState;

final class TestUiServices implements DiagnosticsSink, I18nService {
    final List<DiagnosticsEvent> events = new ArrayList<>();
    boolean stopped;

    UiHost host() {
        UiHost host = new UiHost(this, () -> 1, () -> 10);
        host.bind(this, () -> stopped);
        host.sessionChanged(new SessionId("sample"), new DimensionId(0));
        return host;
    }

    public String activeLocale() { return "zh_CN"; }
    public String translate(String key, Object... args) { return key; }
    public boolean hasKey(String key) { return true; }
    public void record(DiagnosticsEvent event) { events.add(event); }
    public DiagnosticsHealthSnapshot health() {
        return new DiagnosticsHealthSnapshot(DiagnosticsHealthState.HEALTHY, 0, 200, 0, "");
    }
    public void openWorldSession(SessionId s, DimensionId d, long t) { throw new AssertionError(); }
    public void closeWorldSession(SessionId s, String r, long t) { throw new AssertionError(); }
    public void openTaskArchive(TaskId k, SessionId s, String p, String name, long t) { throw new AssertionError(); }
    public void closeTaskArchive(TaskId k, TaskState s, String c, String m, long t) { throw new AssertionError(); }
    public void submitSnapshot(FieldSnapshotRequest request) { throw new AssertionError(); }
    public boolean reserveBudget(ActionId a, int count) { throw new AssertionError(); }
    public void releaseUnusedReservation(ActionId a) { throw new AssertionError(); }
    public Optional<String> activeLogDirectoryPath() { throw new AssertionError(); }
    public Optional<String> taskArchiveDirectoryPath(TaskId k) { throw new AssertionError(); }
}
