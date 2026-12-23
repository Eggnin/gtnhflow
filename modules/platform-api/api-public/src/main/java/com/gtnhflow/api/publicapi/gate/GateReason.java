package com.gtnhflow.api.publicapi.gate;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Structured gate rejection or deferral explanation with measured diagnostic values.
 */
public final class GateReason {

    private final GateId gateId;
    private final String reasonCode;
    private final String message;
    private final Map<String, String> measuredValues;

    public GateReason(GateId gateId, String reasonCode, String message, Map<String, String> measuredValues) {
        this.gateId = Objects.requireNonNull(gateId, "gateId");
        this.reasonCode = requireNonBlank(reasonCode, "reasonCode");
        this.message = message == null ? "" : message;
        this.measuredValues = copyMeasured(measuredValues);
    }

    public GateId gateId() {
        return gateId;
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

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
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
        if (!(o instanceof GateReason)) {
            return false;
        }
        GateReason other = (GateReason) o;
        return gateId == other.gateId
            && reasonCode.equals(other.reasonCode)
            && message.equals(other.message)
            && measuredValues.equals(other.measuredValues);
    }

    @Override
    public int hashCode() {
        return Objects.hash(gateId, reasonCode, message, measuredValues);
    }

    @Override
    public String toString() {
        return gateId + ":" + reasonCode + (message.isEmpty() ? "" : " (" + message + ")");
    }
}
