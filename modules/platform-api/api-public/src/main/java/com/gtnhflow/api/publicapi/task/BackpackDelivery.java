package com.gtnhflow.api.publicapi.task;

import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

/** An explicitly selected destination and its pre-transfer contents, never proof of receipt. */
public final class BackpackDelivery {
    private final SlotSnapshot before;
    private final long quantity;

    public BackpackDelivery(SlotSnapshot before, long quantity) {
        if (before.slotIndex() >= 36 || (before.presence() != SlotPresence.EMPTY
            && before.presence() != SlotPresence.OCCUPIED) || quantity <= 0 || quantity > 64 - before.count()) {
            throw new IllegalArgumentException("背包目标格或补入数量无效");
        }
        this.before = before;
        this.quantity = quantity;
    }

    public SlotSnapshot before() { return before; }
    public long quantity() { return quantity; }
}
