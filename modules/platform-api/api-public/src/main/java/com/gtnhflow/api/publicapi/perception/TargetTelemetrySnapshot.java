package com.gtnhflow.api.publicapi.perception;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;

/**
 * Deeply immutable device/target telemetry snapshot with explicit epistemic state per field
 * (specs/platform-perception.md §1-§2).
 */
public final class TargetTelemetrySnapshot {

    private final TargetRef targetRef;
    private final SnapshotStamp stamp;
    private final EvidenceValue<Boolean> chunkLoaded;
    private final EvidenceValue<Boolean> targetPresent;
    private final EvidenceValue<Boolean> active;
    private final EvidenceValue<Boolean> allowedToWork;
    private final EvidenceValue<Long> energyStored;
    private final EvidenceValue<Long> energyCapacity;
    private final EvidenceValue<Integer> progressTicks;
    private final EvidenceValue<Integer> maxProgressTicks;
    private final Map<String, EvidenceValue<String>> attributes;

    public TargetTelemetrySnapshot(
        TargetRef targetRef,
        SnapshotStamp stamp,
        EvidenceValue<Boolean> chunkLoaded,
        EvidenceValue<Boolean> targetPresent,
        EvidenceValue<Boolean> active,
        EvidenceValue<Boolean> allowedToWork,
        EvidenceValue<Long> energyStored,
        EvidenceValue<Long> energyCapacity,
        EvidenceValue<Integer> progressTicks,
        EvidenceValue<Integer> maxProgressTicks,
        Map<String, EvidenceValue<String>> attributes) {
        this.targetRef = Objects.requireNonNull(targetRef, "targetRef");
        this.stamp = Objects.requireNonNull(stamp, "stamp");
        this.chunkLoaded = Objects.requireNonNull(chunkLoaded, "chunkLoaded");
        this.targetPresent = Objects.requireNonNull(targetPresent, "targetPresent");
        this.active = Objects.requireNonNull(active, "active");
        this.allowedToWork = Objects.requireNonNull(allowedToWork, "allowedToWork");
        this.energyStored = Objects.requireNonNull(energyStored, "energyStored");
        this.energyCapacity = Objects.requireNonNull(energyCapacity, "energyCapacity");
        this.progressTicks = Objects.requireNonNull(progressTicks, "progressTicks");
        this.maxProgressTicks = Objects.requireNonNull(maxProgressTicks, "maxProgressTicks");
        this.attributes = copyAttributes(attributes);
    }

    public TargetRef targetRef() {
        return targetRef;
    }

    public SnapshotStamp stamp() {
        return stamp;
    }

    public EvidenceValue<Boolean> chunkLoaded() {
        return chunkLoaded;
    }

    public EvidenceValue<Boolean> targetPresent() {
        return targetPresent;
    }

    public EvidenceValue<Boolean> active() {
        return active;
    }

    public EvidenceValue<Boolean> allowedToWork() {
        return allowedToWork;
    }

    public EvidenceValue<Long> energyStored() {
        return energyStored;
    }

    public EvidenceValue<Long> energyCapacity() {
        return energyCapacity;
    }

    public EvidenceValue<Integer> progressTicks() {
        return progressTicks;
    }

    public EvidenceValue<Integer> maxProgressTicks() {
        return maxProgressTicks;
    }

    public Map<String, EvidenceValue<String>> attributes() {
        return attributes;
    }

    private static Map<String, EvidenceValue<String>> copyAttributes(Map<String, EvidenceValue<String>> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, EvidenceValue<String>> copy = new LinkedHashMap<String, EvidenceValue<String>>(input.size());
        for (Map.Entry<String, EvidenceValue<String>> entry : input.entrySet()) {
            copy.put(
                Objects.requireNonNull(entry.getKey(), "attribute key"),
                Objects.requireNonNull(entry.getValue(), "attribute value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof TargetTelemetrySnapshot)) {
            return false;
        }
        TargetTelemetrySnapshot other = (TargetTelemetrySnapshot) o;
        return targetRef.equals(other.targetRef)
            && stamp.equals(other.stamp)
            && chunkLoaded.equals(other.chunkLoaded)
            && targetPresent.equals(other.targetPresent)
            && active.equals(other.active)
            && allowedToWork.equals(other.allowedToWork)
            && energyStored.equals(other.energyStored)
            && energyCapacity.equals(other.energyCapacity)
            && progressTicks.equals(other.progressTicks)
            && maxProgressTicks.equals(other.maxProgressTicks)
            && attributes.equals(other.attributes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            targetRef,
            stamp,
            chunkLoaded,
            targetPresent,
            active,
            allowedToWork,
            energyStored,
            energyCapacity,
            progressTicks,
            maxProgressTicks,
            attributes);
    }

    @Override
    public String toString() {
        return "TargetTelemetrySnapshot{target=" + targetRef.position()
            + ", source=" + stamp.telemetrySource()
            + ", ver=" + stamp.version()
            + "}";
    }
}
