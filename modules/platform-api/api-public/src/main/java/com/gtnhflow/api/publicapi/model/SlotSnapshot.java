package com.gtnhflow.api.publicapi.model;

import java.util.Objects;
import java.util.Optional;

/**
 * Immutable snapshot of a single item slot, strictly distinguishing unknown, empty, zero-count,
 * and occupied states with non-negative, overflow-safe quantity invariants.
 */
public final class SlotSnapshot {

    private final int slotIndex;
    private final SlotPresence presence;
    private final ItemKey itemKey;
    private final long count;

    private SlotSnapshot(int slotIndex, SlotPresence presence, ItemKey itemKey, long count) {
        if (slotIndex < 0) {
            throw new IllegalArgumentException("slotIndex must be >= 0, got " + slotIndex);
        }
        if (count < 0L) {
            throw new IllegalArgumentException("count must be >= 0, got " + count);
        }
        this.slotIndex = slotIndex;
        this.presence = Objects.requireNonNull(presence, "presence");
        this.itemKey = itemKey;
        this.count = count;
    }

    public static SlotSnapshot unknown(int slotIndex) {
        return new SlotSnapshot(slotIndex, SlotPresence.UNKNOWN, null, 0L);
    }

    public static SlotSnapshot empty(int slotIndex) {
        return new SlotSnapshot(slotIndex, SlotPresence.EMPTY, null, 0L);
    }

    public static SlotSnapshot zeroQuantity(int slotIndex, ItemKey itemKey) {
        return new SlotSnapshot(slotIndex, SlotPresence.ZERO_QUANTITY, Objects.requireNonNull(itemKey, "itemKey"), 0L);
    }

    public static SlotSnapshot occupied(int slotIndex, ItemKey itemKey, long count) {
        Objects.requireNonNull(itemKey, "itemKey");
        if (count <= 0L) {
            throw new IllegalArgumentException("Occupied slot count must be > 0, got " + count);
        }
        return new SlotSnapshot(slotIndex, SlotPresence.OCCUPIED, itemKey, count);
    }

    public int slotIndex() {
        return slotIndex;
    }

    public SlotPresence presence() {
        return presence;
    }

    public Optional<ItemKey> itemKey() {
        return Optional.ofNullable(itemKey);
    }

    public long count() {
        return count;
    }

    public boolean isKnown() {
        return presence != SlotPresence.UNKNOWN;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SlotSnapshot)) {
            return false;
        }
        SlotSnapshot other = (SlotSnapshot) o;
        return slotIndex == other.slotIndex
            && count == other.count
            && presence == other.presence
            && Objects.equals(itemKey, other.itemKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(slotIndex, presence, itemKey, count);
    }

    @Override
    public String toString() {
        return "SlotSnapshot{slot=" + slotIndex
            + ", presence=" + presence
            + (itemKey != null ? ", item=" + itemKey : "")
            + ", count=" + count
            + "}";
    }
}
