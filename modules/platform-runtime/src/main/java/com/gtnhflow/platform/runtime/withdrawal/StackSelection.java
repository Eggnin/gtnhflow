package com.gtnhflow.platform.runtime.withdrawal;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

/** Prefer an exact stack, then a larger single source, then the largest smaller stack. */
final class StackSelection {
    private StackSelection() {}

    static SlotSnapshot choose(List<SlotSnapshot> slots, ItemKey item, long requested) {
        return choose(slots, item, requested, requested);
    }

    static SlotSnapshot choose(List<SlotSnapshot> slots, ItemKey item, long requested, long total) {
        Set<Integer> seen = new HashSet<>();
        long needed = total;
        SlotSnapshot choice = null;
        Comparator<SlotSnapshot> cost = Comparator
            .comparingInt((SlotSnapshot slot) -> slot.count() == requested ? 0 : slot.count() > requested ? 1 : 2)
            .thenComparingLong(slot -> slot.count() >= requested ? slot.count() : -slot.count())
            .thenComparingInt(SlotSnapshot::slotIndex);
        for (SlotSnapshot slot : slots) {
            if (!slot.isKnown() || slot.slotIndex() > Short.MAX_VALUE || !seen.add(slot.slotIndex())
                || slot.presence() == SlotPresence.ZERO_QUANTITY) {
                throw new IllegalStateException("来源槽位不完整或编号重复");
            }
            if (!item.equals(slot.itemKey().orElse(null))) continue;
            if (slot.count() > 64) throw new IllegalStateException("来源不是标准堆叠");
            needed -= Math.min(needed, slot.count());
            if (choice == null || cost.compare(slot, choice) < 0) choice = slot;
        }
        if (requested <= 0 || needed > 0 || choice == null) throw new IllegalStateException("箱内目标物品不足");
        return choice;
    }
}
