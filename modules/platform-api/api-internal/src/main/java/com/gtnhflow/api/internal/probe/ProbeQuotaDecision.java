package com.gtnhflow.api.internal.probe;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Rate-limit, distance, and concurrency quota verdict supplied by {@code platform-perception} to
 * gate G06 for active telemetry probes (specs/platform-perception.md §2).
 */
public final class ProbeQuotaDecision {

    private final boolean allowed;
    private final String reasonCode;
    private final String message;
    private final Map<String, String> measuredValues;

    public ProbeQuotaDecision(
        boolean allowed,
        String reasonCode,
        String message,
        Map<String, String> measuredValues) {
        this.allowed = allowed;
        this.reasonCode = reasonCode == null ? "" : reasonCode;
        this.message = message == null ? "" : message;
        this.measuredValues = copyMeasured(measuredValues);
    }

    public boolean allowed() {
        return allowed;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String message() {
        return message;
    }

    public Map<String, String> measuredValues() {
        return measuredValues;
    }

    private static Map<String, String> copyMeasured(Map<String, String> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> copy = new LinkedHashMap<String, String>(input.size());
        for (Map.Entry<String, String> entry : input.entrySet()) {
            copy.put(
                Objects.requireNonNull(entry.getKey(), "measuredValues key"),
                Objects.requireNonNull(entry.getValue(), "measuredValues value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ProbeQuotaDecision)) {
            return false;
        }
        ProbeQuotaDecision other = (ProbeQuotaDecision) o;
        return allowed == other.allowed
            && reasonCode.equals(other.reasonCode)
            && message.equals(other.message)
            && measuredValues.equals(other.measuredValues);
    }

    @Override
    public int hashCode() {
        return Objects.hash(allowed, reasonCode, message, measuredValues);
    }

    @Override
    public String toString() {
        return "ProbeQuotaDecision{allowed=" + allowed + ", reasonCode='" + reasonCode + "'}";
    }
}
