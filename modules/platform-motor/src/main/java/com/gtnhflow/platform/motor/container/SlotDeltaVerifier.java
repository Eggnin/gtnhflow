package com.gtnhflow.platform.motor.container;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.MotorReasonCodes;

/**
 * Exact before/after slot & cursor delta verifier using {@link ItemKey} identity and overflow-safe
 * quantity arithmetic (specs/platform-motor.md §3, M01/M04/M06).
 *
 * <p>Distinguishes:
 * <ul>
 *   <li>Unrelated slot mutations (e.g. a pipe inserting gold ingots into an independent slot while
 *       iron ingots are withdrawn cleanly) -> records mutation and allows {@code CONFIRMED}.</li>
 *   <li>Source/target/cursor anomalies -> stops immediately and reports {@code UNKNOWN} with
 *       complete before/after slot snapshots.</li>
 *   <li>Post-{@code S32(false)} resync -> classifies into {@code REJECTED} (confirmed no effect),
 *       {@code CONFIRMED} (verified allowed effect), or {@code UNKNOWN} (unexplained cursor item
 *       or conflicting delta).</li>
 * </ul>
 */
public final class SlotDeltaVerifier {

    public static final class TransferExpectation {

        private final String direction;
        private final Integer sourceSlot;
        private final Integer targetSlot;
        private final ItemKey expectedItem;
        private final long expectedUnits;
        private final long targetBeforeUnits;

        public TransferExpectation(
            String direction,
            Integer sourceSlot,
            Integer targetSlot,
            ItemKey expectedItem,
            long expectedUnits) {
            this(direction, sourceSlot, targetSlot, expectedItem, expectedUnits, 0);
        }

        TransferExpectation(String direction, Integer sourceSlot, Integer targetSlot, ItemKey expectedItem,
            long expectedUnits, long targetBeforeUnits) {
            this.direction = direction == null ? MotorParameterKeys.DIR_WITHDRAW : direction;
            this.sourceSlot = sourceSlot;
            this.targetSlot = targetSlot;
            this.expectedItem = expectedItem;
            this.expectedUnits = Math.max(0L, expectedUnits);
            this.targetBeforeUnits = targetBeforeUnits;
        }

        public String direction() {
            return direction;
        }

        public Optional<Integer> sourceSlot() {
            return Optional.ofNullable(sourceSlot);
        }

        public Optional<Integer> targetSlot() {
            return Optional.ofNullable(targetSlot);
        }

        public Optional<ItemKey> expectedItem() {
            return Optional.ofNullable(expectedItem);
        }

        public long expectedUnits() {
            return expectedUnits;
        }
    }

    public static final class VerificationResult {

        private final ActionOutcomeState state;
        private final long verifiedUnits;
        private final String reasonCode;
        private final String message;
        private final boolean unrelatedMutationObserved;
        private final List<String> unrelatedMutationSummary;

        public VerificationResult(
            ActionOutcomeState state,
            long verifiedUnits,
            String reasonCode,
            String message,
            boolean unrelatedMutationObserved,
            List<String> unrelatedMutationSummary) {
            this.state = Objects.requireNonNull(state, "state");
            this.verifiedUnits = Math.max(0L, verifiedUnits);
            this.reasonCode = reasonCode == null ? "" : reasonCode;
            this.message = message == null ? "" : message;
            this.unrelatedMutationObserved = unrelatedMutationObserved;
            this.unrelatedMutationSummary = unrelatedMutationSummary == null
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<String>(unrelatedMutationSummary));
        }

        public ActionOutcomeState state() {
            return state;
        }

        public long verifiedUnits() {
            return verifiedUnits;
        }

        public String reasonCode() {
            return reasonCode;
        }

        public String message() {
            return message;
        }

        public boolean unrelatedMutationObserved() {
            return unrelatedMutationObserved;
        }

        public List<String> unrelatedMutationSummary() {
            return unrelatedMutationSummary;
        }
    }

    /**
     * Verifies a container click outcome against before/after container, player inventory, and
     * cursor snapshots.
     *
     * @param afterS32Rejection {@code true} when evaluating an authoritative resync after
     *                          {@code S32PacketConfirmTransaction(accepted=false)} (M06).
     */
    public VerificationResult verifyContainerClick(
        TransferExpectation expectation,
        List<SlotSnapshot> beforeContainer,
        List<SlotSnapshot> afterContainer,
        List<SlotSnapshot> beforePlayer,
        List<SlotSnapshot> afterPlayer,
        SlotSnapshot beforeCursor,
        SlotSnapshot afterCursor,
        boolean afterS32Rejection) {
        Objects.requireNonNull(expectation, "expectation");

        Map<Integer, SlotSnapshot> source = index(beforeContainer);
        Map<Integer, SlotSnapshot> container = index(afterContainer);
        Map<Integer, SlotSnapshot> inventory = index(beforePlayer);
        Map<Integer, SlotSnapshot> player = index(afterPlayer);
        String direction = expectation.direction();
        boolean pickup = MotorParameterKeys.DIR_PICKUP_TO_CURSOR.equalsIgnoreCase(direction);
        boolean half = MotorParameterKeys.DIR_PICKUP_HALF.equalsIgnoreCase(direction);
        boolean putBack = MotorParameterKeys.DIR_RETURN_ONE.equalsIgnoreCase(direction);
        boolean place = MotorParameterKeys.DIR_PLACE_FROM_CURSOR.equalsIgnoreCase(direction);
        boolean withdraw = MotorParameterKeys.DIR_WITHDRAW.equalsIgnoreCase(direction)
            || MotorParameterKeys.DIR_SHIFT_TRANSFER.equalsIgnoreCase(direction);
        ItemKey item = expectation.expectedItem;
        long units = expectation.expectedUnits;
        Integer src = place ? null : expectation.sourceSlot;
        Integer dst = pickup ? null : expectation.targetSlot;

        if (item == null || units <= 0 || !(withdraw || pickup || place || half || putBack)
            || (place ? dst == null : src == null)) {
            return conflict(MotorReasonCodes.INVALID_PARAMETERS, "缺少可核对的方向、物品、数量或槽号");
        }
        if (source == null || inventory == null || container == null || player == null
            || !source.keySet().equals(container.keySet()) || !inventory.keySet().equals(player.keySet())
            || !validCursor(beforeCursor) || !validCursor(afterCursor)) {
            return conflict(MotorReasonCodes.S32_RESYNC_CONFLICT, "窗口、背包或光标快照不完整");
        }
        if (half || putBack) {
            return verifySplit(half, src, item, units, source, container, inventory.equals(player),
                beforeCursor, afterCursor, afterS32Rejection);
        }
        long initial = expectation.targetBeforeUnits;
        if (initial < 0 || initial > 0 && (!place || initial > 64 - units)
            || (!place && !SlotSnapshot.occupied(src, item, units).equals(source.get(src)))
            || (dst != null && !(initial == 0 ? SlotSnapshot.empty(dst)
                : SlotSnapshot.occupied(dst, item, initial)).equals(inventory.get(dst)))
            || !(place ? SlotSnapshot.occupied(0, item, units) : SlotSnapshot.empty(0)).equals(beforeCursor)) {
            return conflict(MotorReasonCodes.SOURCE_MUTATION_CONFLICT, "来源、目标或光标前值与预期不符");
        }

        List<String> unrelated = new ArrayList<String>();
        for (Map.Entry<Integer, SlotSnapshot> entry : source.entrySet()) {
            Integer slot = entry.getKey();
            SlotSnapshot actual = container.get(slot);
            if (!slot.equals(src) && !entry.getValue().equals(actual)) {
                unrelated.add("slot[" + slot + "]: " + entry.getValue() + " -> " + actual);
            }
        }
        boolean sameSource = place || source.get(src).equals(container.get(src));
        boolean sameCursor = beforeCursor.equals(afterCursor);
        boolean sameInventory = inventory.equals(player);
        if (afterS32Rejection && sameSource && sameCursor && sameInventory) {
            return new VerificationResult(ActionOutcomeState.REJECTED, 0L, MotorReasonCodes.S32_REJECTED_NO_EFFECT,
                "否定回执后完整重同步，相关槽位和光标均未变化", !unrelated.isEmpty(), unrelated);
        }

        // A transfer must leave the entire source empty. A replacement item is not a decrease.
        boolean sourceDone = place || SlotSnapshot.empty(src).equals(container.get(src));
        boolean cursorDone = (pickup ? SlotSnapshot.occupied(0, item, units) : SlotSnapshot.empty(0)).equals(afterCursor);
        long gained = directionalDelta(beforePlayer, afterPlayer, item, true, dst);
        boolean inventoryDone = pickup ? sameInventory : gained == units;
        if (sourceDone && cursorDone && inventoryDone) {
            String code = afterS32Rejection ? MotorReasonCodes.S32_RESYNC_CONFIRMED : MotorReasonCodes.S32_CONFIRMED;
            return new VerificationResult(ActionOutcomeState.CONFIRMED, units, code,
                "已逐槽核对 " + direction + " " + units + " × " + item, !unrelated.isEmpty(), unrelated);
        }
        if (afterS32Rejection && pickup && sameSource && !sameCursor) {
            return conflict(MotorReasonCodes.S32_RESYNC_CONFLICT, "否定回执后光标持物来源无法核对");
        }
        if ((sourceDone || sameSource) && (cursorDone || sameCursor) && (inventoryDone || sameInventory)) {
            return new VerificationResult(ActionOutcomeState.PENDING, 0L, MotorReasonCodes.PENDING_CONFIRMATION,
                "仅部分槽位已同步，等待完整证据", false, null);
        }

        String code = !sourceDone && !sameSource ? MotorReasonCodes.SOURCE_MUTATION_CONFLICT
            : !cursorDone && !sameCursor ? MotorReasonCodes.CURSOR_MISMATCH : MotorReasonCodes.TARGET_MUTATION_CONFLICT;
        return conflict(afterS32Rejection ? MotorReasonCodes.S32_RESYNC_CONFLICT : code,
            "预期 " + units + " × " + item + "，实测源槽 " + container.get(src)
                + "，背包变化 " + gained + "，光标 " + afterCursor);
    }

    /** A right-click changes only the owned cursor and its original chest slot. */
    private static VerificationResult verifySplit(boolean pickup, int slot, ItemKey item, long units,
        Map<Integer, SlotSnapshot> before, Map<Integer, SlotSnapshot> after, boolean sameBag,
        SlotSnapshot cursor, SlotSnapshot result, boolean resync) {
        SlotSnapshot source = before.get(slot);
        if (source == null || !sameBag || !item.equals(source.itemKey().orElse(item))
            || !item.equals(cursor.itemKey().orElse(item)) || source.count() > 64 || cursor.count() > 64
            || (pickup ? cursor.count() != 0 || units != (source.count() + 1) / 2
                : units != 1 || cursor.count() <= 1 || source.count() + cursor.count() > 64)) {
            return conflict(MotorReasonCodes.SOURCE_MUTATION_CONFLICT, "拆堆前值或背包变化不符");
        }
        if (resync && before.equals(after) && cursor.equals(result)) {
            return new VerificationResult(ActionOutcomeState.REJECTED, 0, MotorReasonCodes.S32_REJECTED_NO_EFFECT,
                "重同步已确认拆堆未生效", false, null);
        }
        long delta = pickup ? units : -1;
        long left = source.count() - delta;
        SlotSnapshot expected = left == 0 ? SlotSnapshot.empty(slot) : SlotSnapshot.occupied(slot, item, left);
        if (!expected.equals(after.get(slot))
            || !SlotSnapshot.occupied(0, item, cursor.count() + delta).equals(result)) {
            return conflict(MotorReasonCodes.S32_RESYNC_CONFLICT, "拆堆时原槽与临时持物的增减不符");
        }
        List<String> unrelated = new ArrayList<>();
        before.forEach((index, prior) -> {
            if (index != slot && !prior.equals(after.get(index))) unrelated.add("slot[" + index + "] changed");
        });
        return new VerificationResult(ActionOutcomeState.CONFIRMED, units,
            resync ? MotorReasonCodes.S32_RESYNC_CONFIRMED : MotorReasonCodes.S32_CONFIRMED,
            "已核对拆堆原槽与临时持物", !unrelated.isEmpty(), unrelated);
    }

    private static VerificationResult conflict(String reason, String message) {
        return new VerificationResult(ActionOutcomeState.UNKNOWN, 0L, reason, message, false, null);
    }

    static boolean validCursor(SlotSnapshot cursor) {
        return cursor != null && cursor.slotIndex() == 0 && validSlot(cursor);
    }

    static boolean completeInventory(List<SlotSnapshot> slots) {
        return slots != null && slots.size() == 36 && index(slots) != null
            && slots.stream().allMatch(slot -> slot.slotIndex() < 36);
    }

    static boolean sameLayout(List<SlotSnapshot> before, List<SlotSnapshot> after) {
        Map<Integer, SlotSnapshot> left = index(before);
        Map<Integer, SlotSnapshot> right = index(after);
        return left != null && right != null && left.keySet().equals(right.keySet());
    }

    static boolean sameSlots(List<SlotSnapshot> before, List<SlotSnapshot> after) {
        Map<Integer, SlotSnapshot> left = index(before);
        return left != null && left.equals(index(after));
    }

    private static boolean validSlot(SlotSnapshot slot) {
        return slot != null && (slot.presence() == SlotPresence.EMPTY || slot.presence() == SlotPresence.OCCUPIED);
    }

    private static Map<Integer, SlotSnapshot> index(List<SlotSnapshot> slots) {
        if (slots == null) {
            return null;
        }
        Map<Integer, SlotSnapshot> indexed = new LinkedHashMap<Integer, SlotSnapshot>();
        for (SlotSnapshot slot : slots) {
            if (!validSlot(slot) || indexed.put(slot.slotIndex(), slot) != null) {
                return null;
            }
        }
        return indexed;
    }

    /** Returns -1 on a wrong slot, wrong item, opposite movement, incomplete evidence or overflow. */
    public static long directionalDelta(List<SlotSnapshot> before, List<SlotSnapshot> after,
        ItemKey item, boolean increase, Integer requiredSlot) {
        Map<Integer, SlotSnapshot> left = index(before);
        Map<Integer, SlotSnapshot> right = index(after);
        if (left == null || right == null || !left.keySet().equals(right.keySet())) {
            return -1L;
        }
        long total = 0L;
        for (Map.Entry<Integer, SlotSnapshot> entry : left.entrySet()) {
            SlotSnapshot previous = entry.getValue();
            SlotSnapshot current = right.get(entry.getKey());
            if (previous.equals(current)) {
                continue;
            }
            if ((requiredSlot != null && !requiredSlot.equals(entry.getKey()))
                || !item.equals(previous.itemKey().orElse(item)) || !item.equals(current.itemKey().orElse(item))) {
                return -1L;
            }
            long delta = increase ? current.count() - previous.count() : previous.count() - current.count();
            if (delta < 0 || delta > Long.MAX_VALUE - total) {
                return -1L;
            }
            total += delta;
        }
        return total;
    }
}
