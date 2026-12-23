package com.gtnhflow.api.publicapi.diagnostics;

import com.gtnhflow.api.publicapi.id.ActionId;

/**
 * Asynchronous black-box diagnostics sink contract implemented by {@code platform-diagnostics}.
 *
 * <p>Implementations MUST NEVER perform synchronous disk IO or compression on the client main
 * thread, and MUST NEVER block emergency stop or input release on failure.
 */
public interface DiagnosticsSink {

    void record(DiagnosticsEvent event);

    void submitSnapshot(FieldSnapshotRequest snapshot);

    DiagnosticsHealthSnapshot health();

    boolean reserveBudget(ActionId actionId, int estimatedEvents);

    void releaseUnusedReservation(ActionId actionId);
}
