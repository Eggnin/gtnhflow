package com.gtnhflow.platform.motor.adapter;

import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.MotorReasonCodes;
import com.gtnhflow.platform.motor.container.AtomicExecutionCoordinator;
import com.gtnhflow.platform.motor.container.ProtocolAdapter;
import com.gtnhflow.platform.motor.container.ProtocolChannelType;
import com.gtnhflow.platform.motor.container.SlotDeltaVerifier;

import codechicken.nei.api.IOverlayHandler;

/**
 * Type B protocol adapter for NEI native single-transfer overlay packets
 * (specs/platform-motor.md §3, specs/platform-core.md §2.2).
 *
 * <p>Disabled by default unless explicitly verified; settles strictly by verified net moved units
 * (supporting partial verified completion without replaying the whole batch).
 */
public final class NeiOverlayProtocolAdapter implements ProtocolAdapter {

    public static final String ADAPTER_ID = "nei_overlay";
    public static final String ATTR_SYNC_COMPLETE = "neiSyncComplete";

    private final boolean available;

    public NeiOverlayProtocolAdapter() {
        this(false);
    }

    public NeiOverlayProtocolAdapter(boolean available) {
        this.available = available;
    }

    @Override
    public String adapterId() {
        return ADAPTER_ID;
    }

    @Override
    public ProtocolChannelType protocolType() {
        return ProtocolChannelType.CUSTOM_PACKET_ADAPTER;
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    @Override
    public boolean isPathVerified(Map<String, String> parameters) {
        String direction = parameters.get(MotorParameterKeys.OPERATION_DIRECTION);
        return available && (MotorParameterKeys.DIR_DEPOSIT.equalsIgnoreCase(direction));
    }

    @Override
    public Optional<ProtocolEvaluation> evaluateUpdate(ProtocolEvidence evidence) {
        if (!"true".equalsIgnoreCase(evidence.protocolAttributes().get(ATTR_SYNC_COMPLETE))) {
            return Optional.empty();
        }

        ItemKey expectedItem = AtomicExecutionCoordinator.parseItemKey(evidence.parameters());
        long expectedUnits = parseLong(evidence.parameters().get(MotorParameterKeys.EXPECTED_DELTA_UNITS), 0L);
        if (expectedItem == null || expectedUnits <= 0L) {
            return Optional.of(new ProtocolEvaluation(
                ActionOutcomeState.UNKNOWN,
                0L,
                MotorReasonCodes.INVALID_PARAMETERS,
                "NEI native transfer missing expected item or quantity",
                false));
        }

        long playerConsumed = SlotDeltaVerifier.directionalDelta(
            evidence.beforePlayerSlots(), evidence.afterPlayerSlots(), expectedItem, false, null);
        long targetGained = SlotDeltaVerifier.directionalDelta(
            evidence.beforeTargetSlots(), evidence.afterTargetSlots(), expectedItem, true, null);
        if (playerConsumed == 0L || targetGained == 0L) {
            return Optional.empty();
        }

        if (playerConsumed == targetGained && targetGained > 0L && targetGained <= expectedUnits) {
            return Optional.of(new ProtocolEvaluation(
                ActionOutcomeState.CONFIRMED,
                targetGained,
                MotorReasonCodes.CUSTOM_PROTOCOL_CONFIRMED,
                "NEI native transfer verified " + targetGained + "/" + expectedUnits + " units",
                false));
        }

        return Optional.of(new ProtocolEvaluation(
            ActionOutcomeState.UNKNOWN,
            0L,
            MotorReasonCodes.SOURCE_MUTATION_CONFLICT,
            "NEI native transfer mismatch: playerConsumed=" + playerConsumed
                + ", targetGained=" + targetGained
                + ", expected<=" + expectedUnits,
            false));
    }

    public static boolean isOverlayHandlerInstance(Object handler) {
        return LiveNeiBridge.isOverlayHandler(handler);
    }

    private static long parseLong(String raw, long fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static final class LiveNeiBridge {

        private LiveNeiBridge() {}

        static boolean isOverlayHandler(Object handler) {
            return handler instanceof IOverlayHandler;
        }
    }
}
