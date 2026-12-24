package com.gtnhflow.feature.crafting.core.executor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.VerifiedWindow;

/** A task-local ledger. Only confirmed transfers modify the set of reserved physical slots. */
final class BatchInventory {

    private final Map<Integer, SlotSnapshot> held = new LinkedHashMap<>();
    private final List<SlotSnapshot> receipts = new ArrayList<>();

    BatchInventory(MachineOrderPlan order) {
        for (SlotSnapshot slot : order.approved) held.put(slot.slotIndex(), slot);
    }

    List<SlotSnapshot> sources(MachineOrderPlan.Batch batch) {
        List<SlotSnapshot> sources = new ArrayList<>();
        for (MachineOrderPlan.Stack stack : batch.inputs) {
            SlotSnapshot source = stack.initial != null ? stack.initial : receipts.get(stack.producedBy);
            if (!source.equals(held.get(source.slotIndex())) || source.count() != stack.count
                || !source.itemKey().filter(stack.item::equals).isPresent()) {
                throw new IllegalStateException("缺少已核实的上游产物，请核对背包");
            }
            sources.add(source);
        }
        return Collections.unmodifiableList(sources);
    }

    void verify(VerifiedWindow frame) {
        for (SlotSnapshot expected : held.values()) {
            if (!expected.equals(frame.backpack().get(expected.slotIndex()))) {
                throw new IllegalStateException("订单预留的背包第 " + expected.slotIndex() + " 格已变化，停止加工");
            }
        }
    }

    void pickedUp(SlotSnapshot source) {
        if (!held.remove(source.slotIndex(), source)) throw new IllegalStateException("投料来源没有对应的预留");
    }

    // Reserve only after exact motor confirmation. Recheck the physical slot before any reuse, including after pause.
    void received(MachineOrderPlan.Batch batch, int destination) {
        if (batch.output.producedBy != receipts.size() || held.containsKey(destination)) {
            throw new IllegalStateException("产物批次或指定背包格与预留不符");
        }
        SlotSnapshot expected = SlotSnapshot.occupied(destination, batch.output.item, batch.output.count);
        receipts.add(expected);
        held.put(destination, expected);
    }
}
