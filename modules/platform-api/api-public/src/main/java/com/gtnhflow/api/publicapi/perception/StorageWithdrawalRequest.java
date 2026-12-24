package com.gtnhflow.api.publicapi.perception;

import java.util.HashSet;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;

/**
 * Player selection tied to the displayed evidence. Carries no slot or execution authority.
 * Consumers must revalidate the target, evidence and permissions before acting.
 */
public final class StorageWithdrawalRequest {

    private final TargetRef targetRef;
    private final SnapshotStamp stamp;
    private final ItemKey itemKey;
    private final long quantity;

    public StorageWithdrawalRequest(TargetRef targetRef, SnapshotStamp stamp, ItemKey itemKey, long quantity) {
        this.targetRef = Objects.requireNonNull(targetRef, "targetRef");
        this.stamp = Objects.requireNonNull(stamp, "stamp");
        this.itemKey = Objects.requireNonNull(itemKey, "itemKey");
        if (!targetRef.sessionId().equals(stamp.sessionId()) || !targetRef.dimensionId().equals(stamp.dimensionId())) {
            throw new IllegalArgumentException("stamp must match the target session and dimension");
        }
        if (quantity <= 0L) {
            throw new IllegalArgumentException("quantity must be positive, got " + quantity);
        }
        this.quantity = quantity;
    }

    public TargetRef targetRef() {
        return targetRef;
    }

    public SnapshotStamp stamp() {
        return stamp;
    }

    public ItemKey itemKey() {
        return itemKey;
    }

    public long quantity() {
        return quantity;
    }

    /** Checks the exact selected evidence without interpreting display indices as physical slots. */
    public boolean matchesSelection(ContainerInventorySnapshot snapshot, long nowMonotonicNanos, long maxAgeMs) {
        if (snapshot == null || !targetRef.equals(snapshot.targetRef()) || !stamp.equals(snapshot.stamp())
            || stamp.telemetrySource() == TelemetrySource.FINDIT_HINT || !fresh(stamp, nowMonotonicNanos, maxAgeMs)) {
            return false;
        }
        long remaining = quantity;
        for (SlotSnapshot entry : snapshot.itemSlots()) {
            if (itemKey.equals(entry.itemKey().orElse(null))) {
                if (entry.count() >= remaining) {
                    return true;
                }
                remaining -= entry.count();
            }
        }
        return false;
    }

    /**
     * Returns a read-only candidate from a subsequent trusted window sync. The caller still
     * needs to verify the current window, mapping and authorization through the action gates.
     */
    public OptionalInt uniqueWholeStackSlot(ContainerInventorySnapshot synced, long nowMonotonicNanos, long maxAgeMs) {
        if (synced == null || !targetRef.equals(synced.targetRef()) || !synced.slotOrderTrusted()
            || stamp.telemetrySource() == TelemetrySource.FINDIT_HINT) {
            return OptionalInt.empty();
        }
        SnapshotStamp sync = synced.stamp();
        if (sync.telemetrySource() != TelemetrySource.CONTAINER_SYNC
            || !stamp.sessionId().equals(sync.sessionId()) || !stamp.dimensionId().equals(sync.dimensionId())
            || sync.capturedAtMonotonicNanos() < stamp.capturedAtMonotonicNanos()
            || !fresh(sync, nowMonotonicNanos, maxAgeMs)) {
            return OptionalInt.empty();
        }
        Set<Integer> seen = new HashSet<>();
        OptionalInt candidate = OptionalInt.empty();
        for (SlotSnapshot slot : synced.itemSlots()) {
            int index = slot.slotIndex();
            if (!slot.isKnown() || index > Short.MAX_VALUE || !seen.add(index)) {
                return OptionalInt.empty();
            }
            if (slot.count() == quantity && itemKey.equals(slot.itemKey().orElse(null))) {
                if (candidate.isPresent()) {
                    return OptionalInt.empty();
                }
                candidate = OptionalInt.of(index);
            }
        }
        return candidate;
    }

    private static boolean fresh(SnapshotStamp evidence, long nowMonotonicNanos, long maxAgeMs) {
        return maxAgeMs > 0L && nowMonotonicNanos >= evidence.capturedAtMonotonicNanos()
            && nowMonotonicNanos - evidence.capturedAtMonotonicNanos() >= 0L
            && evidence.freshnessMs(nowMonotonicNanos) <= maxAgeMs;
    }
}
