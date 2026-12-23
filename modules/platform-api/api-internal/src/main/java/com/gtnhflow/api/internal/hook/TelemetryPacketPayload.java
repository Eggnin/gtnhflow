package com.gtnhflow.api.internal.hook;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Pure immutable telemetry payload copied by {@code platform-mixins} from an incoming telemetry
 * packet without retaining any Minecraft packet or NBT references (ARCHITECTURE_RULES.md §2.4 & §3.2).
 */
public final class TelemetryPacketPayload {

    private final int x;
    private final int y;
    private final int z;
    private final String tileTypeId;
    private final Map<String, String> extractedFields;
    private final long receivedAtMonotonicNanos;

    public TelemetryPacketPayload(
        int x,
        int y,
        int z,
        String tileTypeId,
        Map<String, String> extractedFields,
        long receivedAtMonotonicNanos) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.tileTypeId = tileTypeId == null ? "" : tileTypeId;
        this.extractedFields = copyFields(extractedFields);
        this.receivedAtMonotonicNanos = receivedAtMonotonicNanos;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public int z() {
        return z;
    }

    public String tileTypeId() {
        return tileTypeId;
    }

    public Map<String, String> extractedFields() {
        return extractedFields;
    }

    public long receivedAtMonotonicNanos() {
        return receivedAtMonotonicNanos;
    }

    private static Map<String, String> copyFields(Map<String, String> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> copy = new LinkedHashMap<String, String>(input.size());
        for (Map.Entry<String, String> entry : input.entrySet()) {
            copy.put(
                Objects.requireNonNull(entry.getKey(), "extractedFields key"),
                Objects.requireNonNull(entry.getValue(), "extractedFields value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof TelemetryPacketPayload)) {
            return false;
        }
        TelemetryPacketPayload other = (TelemetryPacketPayload) o;
        return x == other.x
            && y == other.y
            && z == other.z
            && receivedAtMonotonicNanos == other.receivedAtMonotonicNanos
            && tileTypeId.equals(other.tileTypeId)
            && extractedFields.equals(other.extractedFields);
    }

    @Override
    public int hashCode() {
        return Objects.hash(x, y, z, tileTypeId, extractedFields, receivedAtMonotonicNanos);
    }

    @Override
    public String toString() {
        return "TelemetryPacketPayload{pos=(" + x + "," + y + "," + z + "), tileTypeId='" + tileTypeId + "'}";
    }
}
