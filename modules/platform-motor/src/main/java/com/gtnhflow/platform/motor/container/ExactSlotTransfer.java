package com.gtnhflow.platform.motor.container;

import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.MotorReasonCodes;
import com.gtnhflow.platform.motor.container.ProtocolAdapter.ProtocolEvaluation;
import com.gtnhflow.platform.motor.container.ProtocolAdapter.ProtocolEvidence;

/** One whole stack between a mapped physical slot and an explicitly designated player slot. */
public final class ExactSlotTransfer {

    private ExactSlotTransfer() {}

    public static boolean requested(Map<String, String> params) {
        String direction = params.get(MotorParameterKeys.OPERATION_DIRECTION);
        return MotorParameterKeys.DIR_DIRECT_INSERT.equals(direction) || MotorParameterKeys.DIR_DIRECT_EXTRACT.equals(direction);
    }

    private static boolean insert(Map<String, String> params) {
        return MotorParameterKeys.DIR_DIRECT_INSERT.equals(params.get(MotorParameterKeys.OPERATION_DIRECTION));
    }

    private static int slot(Map<String, String> params) {
        return AtomicCommand.parseInt(params.get(insert(params) ? "targetSlot" : "sourceSlot"), -1);
    }

    private static int player(Map<String, String> params) {
        return AtomicCommand.parseInt(params.get("playerSlot"), -1);
    }

    private static int units(Map<String, String> params) {
        return AtomicCommand.parseInt(params.get(MotorParameterKeys.EXPECTED_DELTA_UNITS), -1);
    }

    public static boolean valid(Map<String, String> params) {
        return requested(params) && !params.containsKey(insert(params) ? "sourceSlot" : "targetSlot")
            && player(params) >= 0 && player(params) < 36 && slot(params) >= 0 && slot(params) <= Short.MAX_VALUE
            && units(params) > 0 && units(params) <= 64 && AtomicExecutionCoordinator.parseItemKey(params) != null
            && AtomicCommand.parseInt(params.get("backingSlot"), -1) >= 0
            && !params.getOrDefault("actionReference", "").trim().isEmpty() && params.containsKey("windowSequence");
    }

    static boolean matchesBaseline(AtomicCommand command, ContainerSessionState baseline, Map<Integer, Integer> mapping) {
        Map<String, String> params = command.parameters;
        if (!valid(params) || !command.actionId.value().equals(params.get("actionReference"))
            || !Long.toString(baseline.openSequence()).equals(params.get("windowSequence"))
            || !Integer.valueOf(slot(params)).equals(mapping.get(AtomicCommand.parseInt(params.get("backingSlot"), -1)))) {
            return false;
        }
        SlotSnapshot target = baseline.containerSlots().stream().filter(s -> s.slotIndex() == slot(params)).findFirst().orElse(null);
        SlotSnapshot pack = baseline.playerSlots().stream().filter(s -> s.slotIndex() == player(params)).findFirst().orElse(null);
        SlotSnapshot from = insert(params) ? pack : target;
        SlotSnapshot to = insert(params) ? target : pack;
        return from != null && to != null && to.presence() == SlotPresence.EMPTY && from.count() == units(params)
            && from.itemKey().filter(AtomicExecutionCoordinator.parseItemKey(params)::equals).isPresent();
    }

    public static Optional<ProtocolEvaluation> evaluate(ProtocolEvidence evidence) {
        Map<String, String> params = evidence.parameters();
        if (!valid(params)) return conflict();
        // Correlation must come from the bound transport's server update, never from the current UI.
        if (!params.get("actionReference").equals(evidence.protocolAttributes().get("actionReference"))
            || !params.get("windowSequence").equals(evidence.protocolAttributes().get("windowSequence"))) {
            return Optional.empty();
        }
        if (!SlotDeltaVerifier.completeInventory(evidence.beforePlayerSlots())
            || !SlotDeltaVerifier.completeInventory(evidence.afterPlayerSlots())
            || !SlotDeltaVerifier.validCursor(evidence.beforeCursor()) || !SlotDeltaVerifier.validCursor(evidence.afterCursor())
            || evidence.beforeCursor().presence() != SlotPresence.EMPTY || evidence.afterCursor().presence() != SlotPresence.EMPTY) {
            return conflict();
        }
        boolean insert = insert(params);
        ItemKey item = AtomicExecutionCoordinator.parseItemKey(params);
        long targetDelta = SlotDeltaVerifier.directionalDelta(evidence.beforeTargetSlots(), evidence.afterTargetSlots(),
            item, insert, slot(params));
        long playerDelta = SlotDeltaVerifier.directionalDelta(evidence.beforePlayerSlots(), evidence.afterPlayerSlots(),
            item, !insert, player(params));
        long count = units(params);
        if ((targetDelta != 0 && targetDelta != count) || (playerDelta != 0 && playerDelta != count)) return conflict();
        if (targetDelta == 0 || playerDelta == 0) return Optional.empty();
        return Optional.of(new ProtocolEvaluation(ActionOutcomeState.CONFIRMED, count,
            MotorReasonCodes.CUSTOM_PROTOCOL_CONFIRMED, "已核对来源、目标、背包和光标", false));
    }

    private static Optional<ProtocolEvaluation> conflict() {
        return Optional.of(new ProtocolEvaluation(ActionOutcomeState.UNKNOWN, 0,
            MotorReasonCodes.SOURCE_MUTATION_CONFLICT, "转移回执与指定槽位或数量不符", false));
    }
}
