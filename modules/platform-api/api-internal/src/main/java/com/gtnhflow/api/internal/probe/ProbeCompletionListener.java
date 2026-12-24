package com.gtnhflow.api.internal.probe;

/**
 * Main-thread callback channel delivering active probe completion, failure, or timeout events
 * from {@code platform-perception} back to {@code platform-runtime}.
 */
public interface ProbeCompletionListener {

    void onProbeCompleted(ProbeCompletionEvent event);
}
