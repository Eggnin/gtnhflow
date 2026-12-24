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

import appeng.container.AEBaseContainer;
import net.minecraft.inventory.Container;

/**
 * Type B protocol adapter for Applied Energistics 2 terminals (specs/platform-motor.md §3, M02).
 *
 * <p>Critical safety invariant: a {@code PacketMEInventoryUpdate} network-total delta alone NEVER
 * proves that a withdrawal/deposit succeeded for this player. Settlement strictly requires
 * corroborated player inventory or cursor delta matching the expected {@link ItemKey}.
 */
public final class Ae2TerminalProtocolAdapter implements ProtocolAdapter {

    public static final String ADAPTER_ID = "ae2_terminal";
    public static final String ATTR_PLAYER_INV_SYNCED = "playerInventorySynced";
    public static final String ATTR_ME_NETWORK_DELTA_ONLY = "meNetworkDeltaOnly";

    private final boolean available;

    public Ae2TerminalProtocolAdapter() {
        this(false);
    }

    public Ae2TerminalProtocolAdapter(boolean available) {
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
        return available && ("TAKE_SINGLE".equals(direction) || "FILL_CARRIER".equals(direction)
            || MotorParameterKeys.DIR_WITHDRAW.equalsIgnoreCase(direction)
            || MotorParameterKeys.DIR_DEPOSIT.equalsIgnoreCase(direction));
    }

    /**
     * Ported from GTNHRTS {@code Ae2Withdrawal}: guards bulk stack clicks against over-pulling
     * fluid cells or items with per-unit capacity > 1.
     */
    public static boolean canTakeFullStack(long requestedUnits, int maxStack, int unitsPerItem) {
        return unitsPerItem > 0 && maxStack > 0 && requestedUnits >= (long) maxStack * (long) unitsPerItem;
    }

    @Override
    public Optional<ProtocolEvaluation> evaluateUpdate(ProtocolEvidence evidence) {
        Map<String, String> attrs = evidence.protocolAttributes();
        if (!"true".equalsIgnoreCase(attrs.get(ATTR_PLAYER_INV_SYNCED))
            || "true".equalsIgnoreCase(attrs.get(ATTR_ME_NETWORK_DELTA_ONLY))) {
            // PacketMEInventoryUpdate total delta alone cannot confirm withdrawal/deposit (M02).
            return Optional.empty();
        }

        ItemKey expectedItem = AtomicExecutionCoordinator.parseItemKey(evidence.parameters());
        long expectedUnits = parseLong(evidence.parameters().get(MotorParameterKeys.EXPECTED_DELTA_UNITS), 0L);
        if (expectedItem == null || expectedUnits <= 0L) {
            return Optional.of(new ProtocolEvaluation(
                ActionOutcomeState.UNKNOWN,
                0L,
                MotorReasonCodes.INVALID_PARAMETERS,
                "AE2 protocol verification missing expected item or quantity",
                false));
        }

        String direction = evidence.parameters().getOrDefault(
            MotorParameterKeys.OPERATION_DIRECTION,
            MotorParameterKeys.DIR_WITHDRAW);

        boolean increase = MotorParameterKeys.DIR_WITHDRAW.equalsIgnoreCase(direction);
        long moved = SlotDeltaVerifier.directionalDelta(
            evidence.beforePlayerSlots(), evidence.afterPlayerSlots(), expectedItem, increase, null);
        if (moved == 0L) {
            return Optional.empty();
        }
        if (moved > 0L && moved <= expectedUnits && evidence.beforeCursor().equals(evidence.afterCursor())) {
            return Optional.of(new ProtocolEvaluation(ActionOutcomeState.CONFIRMED, moved,
                MotorReasonCodes.CUSTOM_PROTOCOL_CONFIRMED, "已核对玩家背包变化 " + moved, false));
        }
        return Optional.of(new ProtocolEvaluation(ActionOutcomeState.UNKNOWN, 0L,
            MotorReasonCodes.TARGET_MUTATION_CONFLICT, "玩家背包或光标变化与请求不符", false));
    }

    /**
     * Live MC 1.7.10 bridge check encapsulated strictly inside {@code adapter/}.
     */
    public static boolean isAe2Container(Object containerObj) {
        return LiveAe2Bridge.isAe2Container(containerObj);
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

    private static final class LiveAe2Bridge {

        private LiveAe2Bridge() {}

        static boolean isAe2Container(Object obj) {
            return obj instanceof Container && obj instanceof AEBaseContainer;
        }
    }
}
