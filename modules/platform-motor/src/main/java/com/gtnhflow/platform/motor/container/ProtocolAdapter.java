package com.gtnhflow.platform.motor.container;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

/**
 * Pluggable protocol adapter SPI for Type B (AE2/MUI/NEI custom packets) and Type C
 * (StorageDrawers/JABBA/GT digital chest & tank direct block interactions)
 * (specs/platform-motor.md §3, ARCHITECTURE_RULES.md §8.2).
 *
 * <p>All third-party mod class names MUST remain encapsulated inside implementations under
 * {@code com.gtnhflow.platform.motor.adapter}.
 */
public interface ProtocolAdapter {

    String adapterId();

    ProtocolChannelType protocolType();

    boolean isAvailable();

    /**
     * Unverified custom paths MUST default to disabled (specs/platform-motor.md §3).
     */
    boolean isPathVerified(Map<String, String> parameters);

    /**
     * Evaluates an incoming protocol update against the pre-action baseline.
     * Returning {@link Optional#empty()} keeps the action {@code PENDING} waiting for
     * authoritative evidence (for example, AE2 network total delta without player inventory sync).
     */
    Optional<ProtocolEvaluation> evaluateUpdate(ProtocolEvidence evidence);

    /**
     * Immutable evidence snapshot delivered to a {@link ProtocolAdapter}.
     */
    final class ProtocolEvidence {

        private final String adapterId;
        private final Map<String, String> parameters;
        private final List<SlotSnapshot> beforeTargetSlots;
        private final List<SlotSnapshot> afterTargetSlots;
        private final List<SlotSnapshot> beforePlayerSlots;
        private final List<SlotSnapshot> afterPlayerSlots;
        private final SlotSnapshot beforeCursor;
        private final SlotSnapshot afterCursor;
        private final List<FluidSlotSnapshot> beforeFluids;
        private final List<FluidSlotSnapshot> afterFluids;
        private final Map<String, String> protocolAttributes;

        public ProtocolEvidence(
            String adapterId,
            Map<String, String> parameters,
            List<SlotSnapshot> beforeTargetSlots,
            List<SlotSnapshot> afterTargetSlots,
            List<SlotSnapshot> beforePlayerSlots,
            List<SlotSnapshot> afterPlayerSlots,
            SlotSnapshot beforeCursor,
            SlotSnapshot afterCursor,
            List<FluidSlotSnapshot> beforeFluids,
            List<FluidSlotSnapshot> afterFluids,
            Map<String, String> protocolAttributes) {
            this.adapterId = adapterId;
            this.parameters = parameters == null
                ? java.util.Collections.<String, String>emptyMap()
                : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<String, String>(parameters));
            this.beforeTargetSlots = copySlots(beforeTargetSlots);
            this.afterTargetSlots = copySlots(afterTargetSlots);
            this.beforePlayerSlots = copySlots(beforePlayerSlots);
            this.afterPlayerSlots = copySlots(afterPlayerSlots);
            this.beforeCursor = beforeCursor;
            this.afterCursor = afterCursor;
            this.beforeFluids = copyFluids(beforeFluids);
            this.afterFluids = copyFluids(afterFluids);
            this.protocolAttributes = protocolAttributes == null
                ? java.util.Collections.<String, String>emptyMap()
                : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<String, String>(protocolAttributes));
        }

        public String adapterId() {
            return adapterId;
        }

        public Map<String, String> parameters() {
            return parameters;
        }

        public List<SlotSnapshot> beforeTargetSlots() {
            return beforeTargetSlots;
        }

        public List<SlotSnapshot> afterTargetSlots() {
            return afterTargetSlots;
        }

        public List<SlotSnapshot> beforePlayerSlots() {
            return beforePlayerSlots;
        }

        public List<SlotSnapshot> afterPlayerSlots() {
            return afterPlayerSlots;
        }

        public SlotSnapshot beforeCursor() {
            return beforeCursor;
        }

        public SlotSnapshot afterCursor() {
            return afterCursor;
        }

        public List<FluidSlotSnapshot> beforeFluids() {
            return beforeFluids;
        }

        public List<FluidSlotSnapshot> afterFluids() {
            return afterFluids;
        }

        public Map<String, String> protocolAttributes() {
            return protocolAttributes;
        }

        private static List<SlotSnapshot> copySlots(List<SlotSnapshot> input) {
            if (input == null || input.isEmpty()) {
                return java.util.Collections.emptyList();
            }
            return java.util.Collections.unmodifiableList(new java.util.ArrayList<SlotSnapshot>(input));
        }

        private static List<FluidSlotSnapshot> copyFluids(List<FluidSlotSnapshot> input) {
            if (input == null || input.isEmpty()) {
                return java.util.Collections.emptyList();
            }
            return java.util.Collections.unmodifiableList(new java.util.ArrayList<FluidSlotSnapshot>(input));
        }
    }

    /**
     * Factual verification result returned by a {@link ProtocolAdapter}.
     */
    final class ProtocolEvaluation {

        private final ActionOutcomeState state;
        private final long verifiedUnits;
        private final String reasonCode;
        private final String message;
        private final boolean unrelatedMutationObserved;

        public ProtocolEvaluation(
            ActionOutcomeState state,
            long verifiedUnits,
            String reasonCode,
            String message,
            boolean unrelatedMutationObserved) {
            this.state = java.util.Objects.requireNonNull(state, "state");
            this.verifiedUnits = Math.max(0L, verifiedUnits);
            this.reasonCode = reasonCode == null ? "" : reasonCode;
            this.message = message == null ? "" : message;
            this.unrelatedMutationObserved = unrelatedMutationObserved;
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
    }
}
