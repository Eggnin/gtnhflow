package com.gtnhflow.platform.motor.container;

import java.util.Collections;
import java.util.List;

import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.MotorPlayerController;
import com.gtnhflow.platform.motor.MotorReasonCodes;
import com.gtnhflow.platform.motor.container.SlotDeltaVerifier.TransferExpectation;
import com.gtnhflow.platform.motor.container.SlotDeltaVerifier.VerificationResult;

/** Two independently authorized mode-0 clicks. A confirmed placement need not remain in a consuming slot. */
final class MappedSlotOperation {
    private MappedSlotOperation() {}

    static boolean insert(String direction) {
        return MotorParameterKeys.DIR_PICKUP_PLAYER.equals(direction) || MotorParameterKeys.DIR_PLACE_IN_SLOT.equals(direction)
            || MotorParameterKeys.DIR_PICKUP_FOR_SPLIT.equals(direction) || MotorParameterKeys.DIR_SPLIT_TO_PLAYER.equals(direction);
    }

    static boolean eligible(MotorPlayerController player, ContainerSessionState session, WindowLayout layout,
        String direction, int slot, ItemKey item, long units, int counterpart, int button, long before) {
        if (item == null || units <= 0 || units > 64 || slot < 0
            || !layout.position().equals(session.targetRef().position())) return false;
        if (MotorParameterKeys.DIR_SPLIT_TO_PLAYER.equals(direction)) {
            if (slot < 9 && slot != counterpart) return false;
            SlotSnapshot hand = session.cursorSlot();
            Integer mapped = layout.backpack().get(slot);
            return mapped != null && mapped == player.playerWindowSlot(session.windowId(), slot)
                && before >= 0 && before <= 64 - units
                && session.canDistribute(counterpart, hand) && hand.itemKey().filter(item::equals).isPresent()
                && (button == 0 ? units == hand.count() : button == 1 && units == 1 && hand.count() > 1)
                && session.playerSlots().contains(before == 0 ? SlotSnapshot.empty(slot) : SlotSnapshot.occupied(slot, item, before));
        }
        if (button != 0) return false;
        if (MotorParameterKeys.DIR_PICKUP_PLAYER.equals(direction) || MotorParameterKeys.DIR_PICKUP_FOR_SPLIT.equals(direction)) {
            Integer actual = layout.backpack().get(slot);
            return actual != null && actual == player.playerWindowSlot(session.windowId(), slot)
                && session.cursorSlot().equals(SlotSnapshot.empty(0))
                && session.playerSlots().contains(SlotSnapshot.occupied(slot, item, units))
                && (MotorParameterKeys.DIR_PICKUP_FOR_SPLIT.equals(direction)
                    || layout.inputs().containsValue(counterpart) && session.containerSlots().contains(SlotSnapshot.empty(counterpart))
                    && player.windowTransport().filter(t -> t.canPlaceFromPlayer(slot, counterpart)).isPresent());
        }
        return layout.inputs().containsValue(slot) && session.containerSlots().contains(SlotSnapshot.empty(slot))
            && counterpart >= 0 && counterpart < 36 && session.playerSlots().contains(SlotSnapshot.empty(counterpart))
            && session.canDeposit(counterpart, slot, SlotSnapshot.occupied(0, item, units));
    }

    static VerificationResult verify(TransferExpectation intent, List<SlotSnapshot> before, List<SlotSnapshot> after,
        List<SlotSnapshot> bag, List<SlotSnapshot> updated, SlotSnapshot hand, SlotSnapshot result, boolean rejected) {
        ItemKey item = intent.expectedItem().get();
        long units = intent.expectedUnits();
        boolean sameDevice = SlotDeltaVerifier.sameSlots(before, after);
        boolean sameBag = SlotDeltaVerifier.sameSlots(bag, updated);
        if (rejected && sameBag && sameDevice && hand.equals(result)) {
            return new VerificationResult(ActionOutcomeState.REJECTED, 0, MotorReasonCodes.S32_REJECTED_NO_EFFECT,
                "拒绝后重同步，背包、持物和设备未变化", false, null);
        }
        boolean ok;
        if (MotorParameterKeys.DIR_SPLIT_TO_PLAYER.equals(intent.direction())) {
            long left = hand.count() - units;
            ok = left >= 0 && sameDevice && hand.itemKey().filter(item::equals).isPresent()
                && (left == 0 ? SlotSnapshot.empty(0) : SlotSnapshot.occupied(0, item, left)).equals(result)
                && SlotDeltaVerifier.directionalDelta(bag, updated, item, true, intent.targetSlot().get()) == units;
        } else if (MotorParameterKeys.DIR_PICKUP_PLAYER.equals(intent.direction())
            || MotorParameterKeys.DIR_PICKUP_FOR_SPLIT.equals(intent.direction())) {
            int source = intent.sourceSlot().get();
            ok = sameDevice && SlotSnapshot.empty(0).equals(hand) && SlotSnapshot.occupied(0, item, units).equals(result)
                && bag.contains(SlotSnapshot.occupied(source, item, units)) && updated.contains(SlotSnapshot.empty(source))
                && SlotDeltaVerifier.directionalDelta(bag, updated, item, false, source) == units;
        } else {
            int target = intent.targetSlot().get();
            boolean stored = SlotDeltaVerifier.directionalDelta(before, after, item, true, target) == units;
            // Only a positive, matched S32 allows immediate consumption. A negative reply with a
            // missing cursor stack and empty destination is ambiguous even after resynchronization.
            ok = sameBag && SlotSnapshot.occupied(0, item, units).equals(hand) && SlotSnapshot.empty(0).equals(result)
                && before.contains(SlotSnapshot.empty(target)) && (stored || (!rejected && sameDevice));
        }
        return new VerificationResult(ok ? ActionOutcomeState.CONFIRMED : ActionOutcomeState.UNKNOWN, ok ? units : 0,
            ok ? (rejected ? MotorReasonCodes.S32_RESYNC_CONFIRMED : MotorReasonCodes.S32_CONFIRMED)
                : MotorReasonCodes.TARGET_MUTATION_CONFLICT,
            ok ? "已核对指定槽位与临时持物交易" : "指定槽位或持物变化与交易不符", false, Collections.emptyList());
    }
}
