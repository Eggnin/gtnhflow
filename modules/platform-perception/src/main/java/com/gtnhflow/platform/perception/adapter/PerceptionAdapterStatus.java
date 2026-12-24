package com.gtnhflow.platform.perception.adapter;

import java.util.Objects;

/**
 * Immutable availability status for an optional external perception adapter
 * (ARCHITECTURE_RULES.md §8.2, specs/platform-perception.md §3.4).
 */
public final class PerceptionAdapterStatus {

    private final String adapterId;
    private final boolean available;
    private final String reasonCode;
    private final String detail;

    private PerceptionAdapterStatus(String adapterId, boolean available, String reasonCode, String detail) {
        this.adapterId = Objects.requireNonNull(adapterId, "adapterId");
        this.available = available;
        this.reasonCode = reasonCode == null ? "" : reasonCode;
        this.detail = detail == null ? "" : detail;
    }

    public static PerceptionAdapterStatus available(String adapterId, String detail) {
        return new PerceptionAdapterStatus(adapterId, true, "AVAILABLE", detail);
    }

    public static PerceptionAdapterStatus unavailable(String adapterId, String reasonCode, String detail) {
        return new PerceptionAdapterStatus(
            adapterId,
            false,
            reasonCode == null || reasonCode.trim().isEmpty() ? "ADAPTER_UNAVAILABLE" : reasonCode,
            detail);
    }

    public String adapterId() {
        return adapterId;
    }

    public boolean available() {
        return available;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String detail() {
        return detail;
    }
}
