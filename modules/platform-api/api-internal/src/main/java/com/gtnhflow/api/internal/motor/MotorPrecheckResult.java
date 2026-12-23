package com.gtnhflow.api.internal.motor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Physical feasibility report supplied by {@code platform-motor} to gate G06.
 */
public final class MotorPrecheckResult {

    private final boolean feasible;
    private final String reasonCode;
    private final String message;
    private final Map<String, String> measuredValues;

    public MotorPrecheckResult(
        boolean feasible,
        String reasonCode,
        String message,
        Map<String, String> measuredValues) {
        this.feasible = feasible;
        this.reasonCode = reasonCode == null ? "" : reasonCode;
        this.message = message == null ? "" : message;
        this.measuredValues = copyMeasured(measuredValues);
    }

    public boolean feasible() {
        return feasible;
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
        if (!(o instanceof MotorPrecheckResult)) {
            return false;
        }
        MotorPrecheckResult other = (MotorPrecheckResult) o;
        return feasible == other.feasible
            && reasonCode.equals(other.reasonCode)
            && message.equals(other.message)
            && measuredValues.equals(other.measuredValues);
    }

    @Override
    public int hashCode() {
        return Objects.hash(feasible, reasonCode, message, measuredValues);
    }

    @Override
    public String toString() {
        return "MotorPrecheckResult{feasible=" + feasible + ", reasonCode='" + reasonCode + "'}";
    }
}
