package com.gtnhflow.api.publicapi.gate;

import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.perception.WorldPerception;

/**
 * Read-only context supplied to {@link GateCheck} rules during G05 evaluation or UI preview.
 */
public interface GateCheckContext {

    ActionRequest request();

    /** Query-only view, with no session callbacks or active probe capabilities, including in previews. */
    WorldPerception perception();

    boolean isPreviewOnly();

    long nowMonotonicNanos();
}
