package com.gtnhflow.api.publicapi.action;

/**
 * Granular spatial authorization capabilities evaluated at G02 (specs/platform-perception.md §3).
 */
public enum AccessCapability {
    VIEW,
    OPEN,
    EXTRACT,
    INSERT,
    INTERACT,
    SELECT_HOTBAR
}
