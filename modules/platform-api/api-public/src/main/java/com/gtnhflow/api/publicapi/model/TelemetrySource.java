package com.gtnhflow.api.publicapi.model;

/**
 * Evidence provenance tiers defined in specs/platform-perception.md §1.
 */
public enum TelemetrySource {
    FINDIT_HINT,
    HOLO_CACHE,
    WAILA_TELEMETRY,
    CONTAINER_SYNC,
    CLIENT_WORLD
}
