package com.gtnhflow.feature.crafting.core.executor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.VerifiedWindow;
import com.gtnhflow.api.publicapi.task.BackpackDelivery;

/** Distribute selected backpack surplus inside the verified device window, before the first input click. */
final class StackArrangement {
    private final Map<Integer, SlotSnapshot> expected = new LinkedHashMap<>();
    private final List<Click> clicks = new ArrayList<>();
    private int index;

    StackArrangement(SupplyPlan plan, Map<SupplyPlan.Line, Map<Integer, Long>> receipts) {
        for (SlotSnapshot slot : plan.before) expected.put(slot.slotIndex(), slot);
        for (SupplyPlan.Line line : plan.lines) {
            if (line.direct()) {
                Map<Integer, Long> actual = receipts.get(line);
                if (actual == null || actual.values().stream().mapToLong(Long::longValue).sum() != line.request.quantity()) {
                    throw new IllegalStateException("抽屉实收与用量不符");
                }
                actual.forEach((slot, gain) -> {
                    SlotSnapshot prior = expected.get(slot);
                    if (prior == null && plan.emptyAtPreview.contains(slot)) prior = SlotSnapshot.empty(slot);
                    ItemKey item = line.request.itemKey();
                    if (prior == null || !item.equals(prior.itemKey().orElse(item)) || gain <= 0 || gain > 64 - prior.count()) {
                        throw new IllegalStateException("抽屉入包格与原选择冲突");
                    }
                    expected.put(slot, SlotSnapshot.occupied(slot, item, prior.count() + gain));
                });
            } else {
                for (BackpackDelivery target : line.targets) {
                    int slot = target.before().slotIndex();
                    expected.put(slot, SlotSnapshot.occupied(slot, line.request.itemKey(), target.before().count() + target.quantity()));
                }
            }
        }

        // Native delivery may merge with a chosen stack or land in a previously empty hotbar slot.
        // Balance only the confirmed gains and selected amounts. Never choose a substitute donor.
        Map<Integer, Long> keep = new LinkedHashMap<>();
        for (SupplyPlan.Split split : plan.splits) keep.put(split.source.slotIndex(), split.remaining);
        Map<Integer, Long> missing = new LinkedHashMap<>();
        for (SlotSnapshot goal : plan.order.approved) {
            int slot = goal.slotIndex();
            SlotSnapshot actual = expected.get(slot);
            if (actual.itemKey().isPresent() && !goal.itemKey().equals(actual.itemKey())) {
                throw new IllegalStateException("入包占用了其他物品的预留格");
            }
            keep.put(slot, goal.count());
            if (goal.count() > actual.count()) missing.put(slot, goal.count() - actual.count());
        }
        for (SlotSnapshot stack : expected.values()) {
            int origin = stack.slotIndex();
            long hand = stack.count();
            long retained = keep.getOrDefault(origin, 0L);
            if (hand <= retained) continue;
            ItemKey item = stack.itemKey().get();
            clicks.add(new Click(origin, origin, item, hand, 0));
            for (SlotSnapshot goal : plan.order.approved) {
                if (hand == retained) break;
                if (!goal.itemKey().equals(stack.itemKey())) continue;
                int destination = goal.slotIndex();
                long left = Math.min(hand - retained, missing.getOrDefault(destination, 0L));
                if (left <= 0) continue;
                missing.put(destination, missing.get(destination) - left);
                while (left > 0) {
                    long units = hand == left ? hand : 1;
                    clicks.add(new Click(origin, destination, item, units, hand));
                    hand -= units;
                    left -= units;
                }
            }
            if (hand != retained) throw new IllegalStateException("实收余量与预留不符");
            if (hand > 0) clicks.add(new Click(origin, origin, item, hand, hand));
        }
        if (missing.values().stream().anyMatch(count -> count > 0)) throw new IllegalStateException("实收未能补足所有用料格");
    }

    int index() { return index; }
    boolean complete() { return index == clicks.size(); }

    Map<String, String> next(VerifiedWindow frame) {
        for (SlotSnapshot row : expected.values()) {
            if (!row.equals(frame.backpack().get(row.slotIndex()))) throw new IllegalStateException("分格前背包已变化");
        }
        Click click = clicks.get(index);
        boolean take = click.held == 0;
        Map<String, String> params = new LinkedHashMap<>();
        params.put("protocolType", "VANILLA_CONTAINER_S32");
        params.put("operationDirection", take ? "PICKUP_FOR_SPLIT" : "SPLIT_TO_PLAYER");
        params.put("clickMode", "0");
        params.put("clickButton", !take && click.units < click.held ? "1" : "0");
        params.put(take ? "sourceSlot" : "targetSlot", Integer.toString(click.slot));
        params.put("playerSlot", Integer.toString(click.origin));
        if (!take) params.put("targetBeforeUnits", Long.toString(expected.get(click.slot).count()));
        params.put("expectedItemRegistry", click.item.registryName());
        params.put("expectedItemMeta", Integer.toString(click.item.meta()));
        click.item.equivalenceNbt().ifPresent(tag -> {
            params.put("expectedItemNbtHash", tag.canonicalHash());
            params.put("expectedItemNbtPayload", tag.canonicalPayload());
        });
        params.put("expectedDeltaUnits", Long.toString(click.units));
        return params;
    }

    SlotSnapshot settle(ActionOutcome receipt) {
        Click click = clicks.get(index);
        if (receipt.verifiedUnits() != click.units || !receipt.affectedResources().contains(
            new ResourceKey("player", new DimensionId(0), "slot:" + click.slot))) {
            throw new IllegalStateException("分格回执与实际背包格不符");
        }
        index++;
        if (click.held == 0) {
            expected.put(click.origin, SlotSnapshot.empty(click.origin));
            return SlotSnapshot.occupied(0, click.item, click.units);
        }
        long total = expected.get(click.slot).count() + click.units;
        expected.put(click.slot, SlotSnapshot.occupied(click.slot, click.item, total));
        return click.held == click.units ? SlotSnapshot.empty(0) : SlotSnapshot.occupied(0, click.item, click.held - click.units);
    }

    private static final class Click {
        final int origin, slot;
        final ItemKey item;
        final long units, held;
        Click(int origin, int slot, ItemKey item, long units, long held) {
            this.origin = origin;
            this.slot = slot;
            this.item = item;
            this.units = units;
            this.held = held;
        }
    }
}
