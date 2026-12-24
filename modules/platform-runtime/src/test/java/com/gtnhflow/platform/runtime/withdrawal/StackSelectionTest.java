package com.gtnhflow.platform.runtime.withdrawal;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

final class StackSelectionTest {

    private final ItemKey item = new ItemKey("test:unit", 3);

    @Test
    void doesNotDependOnDisplayOrderingOrAnExactStack() {
        List<SlotSnapshot> slots = Arrays.asList(at(22, 64), at(8, 8), at(2, 8));
        assertEquals(2, StackSelection.choose(slots, item, 8).slotIndex());
        assertEquals(22, StackSelection.choose(slots, item, 16).slotIndex());
        assertEquals(22, StackSelection.choose(slots, item, 80).slotIndex());
        assertThrows(IllegalStateException.class, () -> StackSelection.choose(slots, item, 81));
        assertThrows(IllegalStateException.class, () -> StackSelection.choose(slots, item, Long.MAX_VALUE));
    }

    @Test
    void sameNameCannotSupplyDifferentMetadataOrTags() {
        List<SlotSnapshot> slots = Arrays.asList(at(0, 5),
            SlotSnapshot.occupied(1, new ItemKey("test:unit", 4), 64),
            SlotSnapshot.occupied(2, new ItemKey("test:unit", 3, new NbtDigest("abc", "tag")), 64));
        assertThrows(IllegalStateException.class, () -> StackSelection.choose(slots, item, 6));
    }

    @Test
    void incompleteOrAmbiguousLayoutCannotSupplyAClick() {
        for (SlotSnapshot other : Arrays.asList(SlotSnapshot.unknown(1), SlotSnapshot.empty(0),
            SlotSnapshot.zeroQuantity(1, item), at(1, 65))) {
            assertThrows(IllegalStateException.class, () -> StackSelection.choose(Arrays.asList(at(0, 8), other), item, 4));
        }
        assertThrows(IllegalStateException.class, () -> StackSelection.choose(Collections.emptyList(), item, 1));
    }

    private SlotSnapshot at(int slot, long count) {
        return SlotSnapshot.occupied(slot, item, count);
    }
}
