package com.gtnhflow.platform.motor.container;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.MotorPlayerController;
import com.gtnhflow.platform.motor.MotorReasonCodes;

/** Extra mode-0 transactions for verified storage input and output slots only. */
final class StorageSlotOperation {

    private StorageSlotOperation() {}

    static boolean handled(String direction) {
        return MotorParameterKeys.DIR_PICKUP_CARRIER.equals(direction)
            || MotorParameterKeys.DIR_INSERT_CARRIER.equals(direction)
            || MotorParameterKeys.DIR_RETURN_INPUT.equals(direction);
    }

    static boolean eligible(MotorPlayerController player, ContainerSessionState session, String direction, int index,
        int button, ItemKey item, long units) {
        if (player.windowTransport()
            .filter(WindowTransport::networkWindow)
            .isPresent()) {
            return MotorParameterKeys.DIR_PICKUP_CARRIER.equals(direction) && button == 0
                && units == 1
                && player.windowTransport()
                    .get()
                    .selectedCarrier(index, item)
                && player.playerWindowSlot(session.windowId(), index) >= 0
                && session.cursorSlot()
                    .equals(SlotSnapshot.empty(0))
                && session.playerSlots()
                    .contains(SlotSnapshot.occupied(index, item, 1));
        }
        if (!player.windowTransport()
            .filter(WindowTransport::machineWindow)
            .isPresent()) return false;
        Map<Integer, Integer> slots = player.backingSlots(session.windowId(), session.targetRef());
        Integer input = slots.get(0), output = slots.get(1);
        if (input == null || output == null || input.equals(output)) return false;
        SlotSnapshot hand = session.cursorSlot();
        if (MotorParameterKeys.DIR_PICKUP_CARRIER.equals(direction)) {
            return index >= 0 && index < 9
                && button == 0
                && units > 0
                && units <= 64
                && player.playerWindowSlot(session.windowId(), index) >= 0
                && hand.equals(SlotSnapshot.empty(0))
                && session.playerSlots()
                    .contains(SlotSnapshot.occupied(index, item, units))
                && session.containerSlots()
                    .contains(SlotSnapshot.empty(input))
                && session.containerSlots()
                    .contains(SlotSnapshot.empty(output));
        }
        if (index != input || button != 1
            || units != 1
            || !session.ownsCursor(hand)
            || !hand.itemKey()
                .filter(item::equals)
                .isPresent())
            return false;
        if (MotorParameterKeys.DIR_RETURN_INPUT.equals(direction)) {
            return hand.count() > 1 && session.canReturnTo(output, hand)
                && session.containerSlots()
                    .stream()
                    .anyMatch(
                        s -> s.slotIndex() == input && item.equals(
                            s.itemKey()
                                .orElse(item))
                            && s.count() < 64);
        }
        return session.containerSlots()
            .contains(SlotSnapshot.empty(input))
            && session.containerSlots()
                .contains(SlotSnapshot.empty(output));
    }

    static SlotDeltaVerifier.VerificationResult verify(SlotDeltaVerifier.TransferExpectation expectation,
        List<SlotSnapshot> before, List<SlotSnapshot> after, List<SlotSnapshot> bag, List<SlotSnapshot> updated,
        SlotSnapshot hand, SlotSnapshot result, boolean resync, long internalBefore, long internalAfter) {
        int slot = expectation.sourceSlot()
            .get();
        ItemKey item = expectation.expectedItem()
            .get();
        long units = expectation.expectedUnits();
        boolean sameBag = SlotDeltaVerifier.sameSlots(bag, updated);
        boolean sameDevice = SlotDeltaVerifier.sameSlots(before, after);
        if (resync && sameBag && sameDevice && hand.equals(result)) {
            return new SlotDeltaVerifier.VerificationResult(
                ActionOutcomeState.REJECTED,
                0,
                MotorReasonCodes.S32_REJECTED_NO_EFFECT,
                "物品未移动",
                false,
                null);
        }
        boolean confirmed;
        if (MotorParameterKeys.DIR_PICKUP_CARRIER.equals(expectation.direction())) {
            confirmed = sameDevice && SlotSnapshot.empty(0)
                .equals(hand)
                && SlotSnapshot.occupied(0, item, units)
                    .equals(result)
                && bag.contains(SlotSnapshot.occupied(slot, item, units))
                && updated.contains(SlotSnapshot.empty(slot))
                && SlotDeltaVerifier.directionalDelta(bag, updated, item, false, slot) == units;
        } else {
            long gain = SlotDeltaVerifier.directionalDelta(before, after, item, true, slot);
            boolean stored = gain == 1;
            if (MotorParameterKeys.DIR_RETURN_INPUT.equals(expectation.direction()) && !resync
                && sameDevice
                && internalBefore >= 0
                && internalAfter == internalBefore + 1) stored = true;
            confirmed = stored && sameBag
                && hand.itemKey()
                    .filter(item::equals)
                    .isPresent()
                && (hand.count() == 1 ? SlotSnapshot.empty(0) : SlotSnapshot.occupied(0, item, hand.count() - 1))
                    .equals(result);
        }
        return new SlotDeltaVerifier.VerificationResult(
            confirmed ? ActionOutcomeState.CONFIRMED : ActionOutcomeState.UNKNOWN,
            confirmed ? units : 0,
            confirmed ? MotorReasonCodes.S32_CONFIRMED : MotorReasonCodes.TARGET_MUTATION_CONFLICT,
            confirmed ? "已核对本轮储物槽与背包变化" : "储物槽与持物变化不符，停止操作",
            false,
            Collections.emptyList());
    }
}
