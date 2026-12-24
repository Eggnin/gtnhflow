package com.gtnhflow.platform.motor.adapter;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.MotorReasonCodes;
import com.gtnhflow.platform.motor.container.AtomicExecutionCoordinator;
import com.gtnhflow.platform.motor.container.ProtocolAdapter.ProtocolEvaluation;
import com.gtnhflow.platform.motor.container.ProtocolAdapter.ProtocolEvidence;

/** One standard dose. Prove the consumed shell, exact filled carrier and the same tank's loss. */
final class FluidTransferVerifier {

    private FluidTransferVerifier() {}

    static CarrierFill parse(Map<String, String> parameters) {
        try {
            String hash = parameters.get(MotorParameterKeys.EMPTY_TAG_HASH);
            String payload = parameters.get(MotorParameterKeys.EMPTY_TAG_PAYLOAD);
            if ((hash == null) != (payload == null)
                || !"1000".equals(parameters.get(MotorParameterKeys.EXPECTED_FLUID_DELTA_MB))
                || !"1000".equals(parameters.get(MotorParameterKeys.EXPECTED_DELTA_UNITS))) return null;
            ItemKey empty = new ItemKey(
                parameters.get(MotorParameterKeys.EMPTY_REGISTRY),
                Integer.parseInt(parameters.get(MotorParameterKeys.EMPTY_META)),
                hash == null ? null : new NbtDigest(hash, payload));
            return new CarrierFill(
                Integer.parseInt(parameters.get(MotorParameterKeys.CARRIER_SLOT)),
                empty,
                AtomicExecutionCoordinator.parseItemKey(parameters),
                new FluidKey(parameters.get(MotorParameterKeys.EXPECTED_FLUID_REGISTRY)),
                Integer.parseInt(parameters.get(MotorParameterKeys.CARRIER_COUNT)),
                1000);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return null;
        }
    }

    static boolean matches(CarrierFill selected, CarrierFill live) {
        return selected != null && live != null
            && selected.empty()
                .equals(live.empty())
            && selected.filled()
                .equals(live.filled())
            && selected.slot() == live.slot()
            && selected.count() == live.count()
            && selected.amountMb() == live.amountMb()
            && selected.fluid()
                .equals(live.fluid());
    }

    static Optional<ProtocolEvaluation> evaluate(ProtocolEvidence e) {
        CarrierFill fill = parse(e.parameters());
        if (fill == null || e.beforeFluids()
            .isEmpty()
            || e.beforeFluids()
                .size()
                != e.afterFluids()
                    .size()
            || !SlotSnapshot.empty(0)
                .equals(e.beforeCursor())
            || !e.beforeCursor()
                .equals(e.afterCursor()))
            return conflict();
        long lost = 0;
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (int i = 0; i < e.beforeFluids()
            .size(); i++) {
            FluidSlotSnapshot before = e.beforeFluids()
                .get(i);
            FluidSlotSnapshot after = e.afterFluids()
                .get(i);
            if (!seen.add(before.tankIndex()) || before.tankIndex() != after.tankIndex()
                || before.capacityMb() != after.capacityMb()
                || before.presence() == com.gtnhflow.api.publicapi.model.SlotPresence.UNKNOWN
                || after.presence() == com.gtnhflow.api.publicapi.model.SlotPresence.UNKNOWN) return conflict();
            if (before.equals(after)) continue;
            if (lost != 0 || !fill.fluid()
                .equals(
                    before.fluidKey()
                        .orElse(null))
                || !fill.fluid()
                    .equals(
                        after.fluidKey()
                            .orElse(fill.fluid())))
                return conflict();
            lost = before.amountMb() - after.amountMb();
            if (lost != fill.amountMb()) return conflict();
        }
        int change = carrierChange(fill, e.beforePlayerSlots(), e.afterPlayerSlots());
        if (change < 0) return conflict();
        if (change == 0 || lost == 0) return Optional.empty();
        return Optional.of(
            new ProtocolEvaluation(
                ActionOutcomeState.CONFIRMED,
                lost,
                MotorReasonCodes.DIRECT_BLOCK_CONFIRMED,
                "原罐减少 1000 mB，背包实收一个对应满容器",
                false));
    }

    static int carrierChange(CarrierFill fill, List<SlotSnapshot> before, List<SlotSnapshot> after) {
        if (before.size() != 36 || after.size() != 36) return -1;
        boolean consumed = false;
        int gained = 0;
        for (int i = 0; i < before.size(); i++) {
            SlotSnapshot a = before.get(i), b = after.get(i);
            if (a.slotIndex() != i || b.slotIndex() != i || !a.isKnown() || !b.isKnown()) return -1;
            if (i == fill.slot() && !SlotSnapshot.occupied(i, fill.empty(), fill.count())
                .equals(a)) return -1;
            if (a.equals(b)) continue;
            if (i == fill.slot()) {
                if (fill.count() == 1 && b.equals(SlotSnapshot.occupied(i, fill.filled(), 1))) gained++;
                else if (!(fill.count() == 1 ? b.equals(SlotSnapshot.empty(i))
                    : b.equals(SlotSnapshot.occupied(i, fill.empty(), fill.count() - 1)))) return -1;
                consumed = true;
            } else {
                if (!fill.filled()
                    .equals(
                        a.itemKey()
                            .orElse(fill.filled()))
                    || !fill.filled()
                        .equals(
                            b.itemKey()
                                .orElse(null))
                    || b.count() - a.count() != 1) return -1;
                gained++;
            }
        }
        return gained > 1 ? -1 : consumed && gained == 1 ? 1 : 0;
    }

    private static Optional<ProtocolEvaluation> conflict() {
        return Optional.of(
            new ProtocolEvaluation(
                ActionOutcomeState.UNKNOWN,
                0,
                MotorReasonCodes.TARGET_MUTATION_CONFLICT,
                "储罐、空容器和已装液容器变化不一致",
                false));
    }
}
