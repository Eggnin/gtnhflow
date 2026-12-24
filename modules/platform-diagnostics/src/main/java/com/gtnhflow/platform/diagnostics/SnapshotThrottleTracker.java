package com.gtnhflow.platform.diagnostics;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;

/**
 * Tracks recent full-topology captures per target so duplicate {@code GATE_REJECT} triggers on the
 * same target within the throttle window (default 5 s) reuse the previous topology snapshot
 * reference instead of re-capturing or re-enqueuing the 33x33 topology (specs/platform-diagnostics.md §3.2, D02).
 */
final class SnapshotThrottleTracker {

    private final long throttleWindowNanos;
    private final Map<TargetKey, CachedTopologyEntry> recentTopologies;

    SnapshotThrottleTracker(long throttleWindowMs) {
        this.throttleWindowNanos = Math.max(0L, throttleWindowMs) * 1_000_000L;
        this.recentTopologies = new HashMap<TargetKey, CachedTopologyEntry>();
    }

    static boolean isGateRejectTrigger(String triggerReason) {
        if (triggerReason == null) {
            return false;
        }
        String upper = triggerReason.toUpperCase(Locale.ROOT);
        if (upper.contains("DEFERRED_SUPPLEMENT") || upper.contains("FULL_CHUNK_EXPORT")) {
            return false;
        }
        return upper.contains("GATE_REJECT") || upper.contains("REJECT");
    }

    synchronized Optional<String> findReusableTopologySnapshot(
        TargetRef targetRef,
        String triggerReason,
        long nowMonotonicNanos) {
        if (throttleWindowNanos == 0L || targetRef == null || !isGateRejectTrigger(triggerReason)) {
            return Optional.empty();
        }
        TargetKey key = TargetKey.from(targetRef);
        CachedTopologyEntry entry = recentTopologies.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        long elapsed = nowMonotonicNanos - entry.capturedAtMonotonicNanos;
        if (elapsed >= 0L && elapsed <= throttleWindowNanos) {
            return Optional.of(entry.snapshotId);
        }
        recentTopologies.remove(key);
        return Optional.empty();
    }

    synchronized void recordTopologyCapture(TargetRef targetRef, String snapshotId, long capturedAtMonotonicNanos) {
        if (targetRef == null || snapshotId == null || snapshotId.isEmpty()) {
            return;
        }
        recentTopologies.put(
            TargetKey.from(targetRef),
            new CachedTopologyEntry(snapshotId, capturedAtMonotonicNanos));
    }

    synchronized void invalidateSession(SessionId sessionId) {
        if (sessionId == null) {
            return;
        }
        recentTopologies.entrySet().removeIf(entry -> entry.getKey().sessionId.equals(sessionId));
    }

    synchronized void clear() {
        recentTopologies.clear();
    }

    private static final class CachedTopologyEntry {

        private final String snapshotId;
        private final long capturedAtMonotonicNanos;

        private CachedTopologyEntry(String snapshotId, long capturedAtMonotonicNanos) {
            this.snapshotId = snapshotId;
            this.capturedAtMonotonicNanos = capturedAtMonotonicNanos;
        }
    }

    private static final class TargetKey {

        private final SessionId sessionId;
        private final int dimensionId;
        private final int x;
        private final int y;
        private final int z;
        private final String endpointId;

        private TargetKey(SessionId sessionId, int dimensionId, int x, int y, int z, String endpointId) {
            this.sessionId = sessionId;
            this.dimensionId = dimensionId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.endpointId = endpointId;
        }

        private static TargetKey from(TargetRef ref) {
            return new TargetKey(
                ref.sessionId(),
                ref.dimensionId().value(),
                ref.position().x(),
                ref.position().y(),
                ref.position().z(),
                ref.endpointId().orElse(""));
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof TargetKey)) {
                return false;
            }
            TargetKey other = (TargetKey) o;
            return dimensionId == other.dimensionId
                && x == other.x
                && y == other.y
                && z == other.z
                && sessionId.equals(other.sessionId)
                && endpointId.equals(other.endpointId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(sessionId, Integer.valueOf(dimensionId), Integer.valueOf(x), Integer.valueOf(y),
                Integer.valueOf(z), endpointId);
        }
    }
}
