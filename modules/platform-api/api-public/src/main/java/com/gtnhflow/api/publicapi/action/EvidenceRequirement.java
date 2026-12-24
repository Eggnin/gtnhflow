package com.gtnhflow.api.publicapi.action;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.model.TelemetrySource;

/**
 * Explicit G04 evidence requirement declared on an {@link ActionRequest} so G04 checks only
 * mandatory applicable fields and knows whether missing/stale telemetry may trigger one bounded
 * read-only refresh probe (specs/platform-core.md §3, A03/A05).
 */
public final class EvidenceRequirement {

    public static final EvidenceRequirement NONE =
        new EvidenceRequirement(Collections.<String>emptySet(), 0L, null, false);

    private final Set<String> requiredTelemetryFields;
    private final long maxFreshnessMs;
    private final TelemetrySource minimumInventoryTrustSource;
    private final boolean allowAutoRefreshProbe;

    public EvidenceRequirement(
        Set<String> requiredTelemetryFields,
        long maxFreshnessMs,
        TelemetrySource minimumInventoryTrustSource,
        boolean allowAutoRefreshProbe) {
        this.requiredTelemetryFields = copyFields(requiredTelemetryFields);
        if (maxFreshnessMs < 0L) {
            throw new IllegalArgumentException("maxFreshnessMs must be >= 0, got " + maxFreshnessMs);
        }
        this.maxFreshnessMs = maxFreshnessMs;
        this.minimumInventoryTrustSource = minimumInventoryTrustSource;
        this.allowAutoRefreshProbe = allowAutoRefreshProbe;
    }

    public Set<String> requiredTelemetryFields() {
        return requiredTelemetryFields;
    }

    public long maxFreshnessMs() {
        return maxFreshnessMs;
    }

    public Optional<TelemetrySource> minimumInventoryTrustSource() {
        return Optional.ofNullable(minimumInventoryTrustSource);
    }

    public boolean allowAutoRefreshProbe() {
        return allowAutoRefreshProbe;
    }

    private static Set<String> copyFields(Set<String> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> copy = new LinkedHashSet<String>(input.size());
        for (String field : input) {
            Objects.requireNonNull(field, "requiredTelemetryFields element");
            String trimmed = field.trim();
            if (trimmed.isEmpty()) {
                throw new IllegalArgumentException("requiredTelemetryFields must not contain blank names");
            }
            copy.add(trimmed);
        }
        return Collections.unmodifiableSet(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof EvidenceRequirement)) {
            return false;
        }
        EvidenceRequirement other = (EvidenceRequirement) o;
        return maxFreshnessMs == other.maxFreshnessMs
            && allowAutoRefreshProbe == other.allowAutoRefreshProbe
            && requiredTelemetryFields.equals(other.requiredTelemetryFields)
            && minimumInventoryTrustSource == other.minimumInventoryTrustSource;
    }

    @Override
    public int hashCode() {
        return Objects.hash(requiredTelemetryFields, maxFreshnessMs, minimumInventoryTrustSource, allowAutoRefreshProbe);
    }

    @Override
    public String toString() {
        return "EvidenceRequirement{fields=" + requiredTelemetryFields
            + ", maxFreshnessMs=" + maxFreshnessMs
            + ", minInventoryTrust=" + minimumInventoryTrustSource
            + ", autoRefresh=" + allowAutoRefreshProbe
            + "}";
    }
}
