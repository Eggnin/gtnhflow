package com.gtnhflow.api.publicapi.model;

import java.util.Objects;
import java.util.Optional;

/**
 * Immutable evidence wrapper that explicitly distinguishes known values from unknown, stale,
 * conflicting, and not-applicable states.
 *
 * @param <T> immutable value type
 */
public final class EvidenceValue<T> {

    private final EvidenceState state;
    private final T value;
    private final String detail;

    private EvidenceValue(EvidenceState state, T value, String detail) {
        this.state = Objects.requireNonNull(state, "state");
        this.value = value;
        this.detail = detail == null ? "" : detail;
    }

    public static <T> EvidenceValue<T> known(T value) {
        return new EvidenceValue<T>(EvidenceState.KNOWN, Objects.requireNonNull(value, "value"), "");
    }

    public static <T> EvidenceValue<T> unknown(String detail) {
        return new EvidenceValue<T>(EvidenceState.UNKNOWN, null, detail);
    }

    public static <T> EvidenceValue<T> stale(T lastKnownValue, String detail) {
        return new EvidenceValue<T>(EvidenceState.STALE, lastKnownValue, detail);
    }

    public static <T> EvidenceValue<T> conflicting(String detail) {
        return new EvidenceValue<T>(EvidenceState.CONFLICTING, null, detail);
    }

    public static <T> EvidenceValue<T> notApplicable(String detail) {
        return new EvidenceValue<T>(EvidenceState.NOT_APPLICABLE, null, detail);
    }

    public EvidenceState state() {
        return state;
    }

    public Optional<T> value() {
        return Optional.ofNullable(value);
    }

    public String detail() {
        return detail;
    }

    public boolean isKnown() {
        return state == EvidenceState.KNOWN;
    }

    public boolean isNotApplicable() {
        return state == EvidenceState.NOT_APPLICABLE;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof EvidenceValue)) {
            return false;
        }
        EvidenceValue<?> other = (EvidenceValue<?>) o;
        return state == other.state && Objects.equals(value, other.value) && detail.equals(other.detail);
    }

    @Override
    public int hashCode() {
        return Objects.hash(state, value, detail);
    }

    @Override
    public String toString() {
        return "EvidenceValue{state=" + state
            + (value != null ? ", value=" + value : "")
            + (!detail.isEmpty() ? ", detail='" + detail + "'" : "")
            + "}";
    }
}
