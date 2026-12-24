package com.gtnhflow.api.publicapi.diagnostics;

/**
 * Write-only event channel. A plugin receives its own revocable channel for one registration.
 * The host validates event ownership before forwarding a copy to the active archive.
 */
@FunctionalInterface
public interface DiagnosticsReporter {

    void record(DiagnosticsEvent event);
}
