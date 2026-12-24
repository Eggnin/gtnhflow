package com.gtnhflow.platform.motor.container;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.AtomicResourceScope;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.motor.MotorParameterKeys;

/**
 * Only the immutable action facts needed for G06, the dispatch recheck and later receipt matching.
 * In particular, neither a permit nor its authority token survives the dispatch call.
 */
final class AtomicCommand {

    // These player resources follow the profile across world dimensions.
    private static final DimensionId PLAYER_DOMAIN = new DimensionId(0);
    private static final ResourceKey CURSOR = new ResourceKey("player", PLAYER_DOMAIN, "cursor");

    final ActionId actionId;
    final TaskId taskId;
    final TaskGeneration generation;
    final ActionKind kind;
    final TargetRef target;
    final Optional<ContainerSessionId> container;
    final Map<String, String> parameters;
    private final AtomicResourceScope scope;

    AtomicCommand(ActionRequest request) {
        actionId = request.actionId();
        taskId = request.taskId();
        generation = request.generation();
        kind = request.actionKind();
        target = request.targetRef();
        container = request.containerSessionId();
        parameters = request.parameters();
        scope = null; // G06 only. The runtime binds the physical scope at G07.
    }

    AtomicCommand(ActionPermit permit) {
        actionId = permit.actionId();
        taskId = permit.taskId();
        generation = permit.generation();
        kind = permit.actionKind();
        target = permit.targetRef();
        container = permit.containerSessionId();
        parameters = permit.boundParameters();
        scope = permit.resourceScope().orElse(null);
    }

    /** Validate the actual protocol footprint independently of the intent's declared resources. */
    boolean coversProtocol() {
        if (scope == null) return false;
        ResourceKey physical = scope.lockBindings().get(target.resourceKey());
        if (physical == null || !physical.dimensionId().equals(target.dimensionId())
            || "player".equals(physical.namespace())) return false;
        boolean targetAffected = scope.possibleEffects().contains(physical);
        if (kind == ActionKind.SELECT_HOTBAR_SLOT) {
            ResourceKey selection = new ResourceKey("player", PLAYER_DOMAIN, "selection");
            if (container.isPresent() || !coversPlayerKey(selection) || !CURSOR.equals(scope.lockBindings().get(CURSOR))) return false;
            for (int i = 0; i < 9; i++) if (!playerSlot(i).equals(scope.lockBindings().get(playerSlot(i)))) return false;
            return true;
        }
        if (kind == ActionKind.OPEN_CONTAINER) return !container.isPresent() && targetAffected;
        if (kind == ActionKind.CLOSE_CONTAINER) return container.isPresent() && targetAffected;
        if (kind == ActionKind.CONTAINER_CLICK) {
            if (!container.isPresent()) return false;
            String direction = parameters.getOrDefault(MotorParameterKeys.OPERATION_DIRECTION,
                MotorParameterKeys.DIR_WITHDRAW);
            if (MotorParameterKeys.DIR_PLACE_IN_SLOT.equals(direction) || MotorParameterKeys.DIR_INSERT_CARRIER.equals(direction) || MotorParameterKeys.DIR_RETURN_INPUT.equals(direction)
                || MotorParameterKeys.DIR_PICKUP_TO_CURSOR.equalsIgnoreCase(direction)
                || MotorParameterKeys.DIR_PICKUP_HALF.equalsIgnoreCase(direction)
                || MotorParameterKeys.DIR_RETURN_ONE.equalsIgnoreCase(direction)) {
                return targetAffected && coversPlayerKey(CURSOR);
            }
            boolean carrier = MotorParameterKeys.DIR_PICKUP_CARRIER.equals(direction) || MotorParameterKeys.DIR_PICKUP_PLAYER.equals(direction)
                || MotorParameterKeys.DIR_PICKUP_FOR_SPLIT.equals(direction);
            if (MotorParameterKeys.DIR_PLACE_FROM_CURSOR.equalsIgnoreCase(direction)
                || MotorParameterKeys.DIR_SPLIT_TO_PLAYER.equals(direction) || carrier) {
                // The open window is an exclusion lock only. The actual destination is in the backpack.
                int slot = parseInt(parameters.get(carrier ? MotorParameterKeys.SOURCE_SLOT : MotorParameterKeys.TARGET_SLOT), -1);
                return !targetAffected && coversPlayerKey(CURSOR) && slot >= 0 && slot < 36
                    && coversPlayerSlot(slot);
            }
        }
        if (kind == ActionKind.ATOMIC_TRANSFER) {
            if (("TAKE_SINGLE".equals(parameters.get(MotorParameterKeys.OPERATION_DIRECTION))
                || "FILL_CARRIER".equals(parameters.get(MotorParameterKeys.OPERATION_DIRECTION))) && !coversPlayerKey(CURSOR)) return false;
            ProtocolChannelType protocol = ProtocolChannelType.parseOrDefault(
                parameters.get(MotorParameterKeys.PROTOCOL_TYPE), ProtocolChannelType.CUSTOM_PACKET_ADAPTER);
            if ((protocol == ProtocolChannelType.CUSTOM_PACKET_ADAPTER) != container.isPresent()) return false;
        }
        // Quick moves and transfer adapters do not prove a narrower set of participating player slots.
        if (!targetAffected || (kind != ActionKind.CONTAINER_CLICK && kind != ActionKind.ATOMIC_TRANSFER)) return false;
        for (int i = 0; i < 36; i++) {
            if (!coversPlayerSlot(i)) return false;
        }
        return true;
    }

    private boolean coversPlayerSlot(int index) {
        return coversPlayerKey(playerSlot(index));
    }

    private static ResourceKey playerSlot(int index) {
        return new ResourceKey("player", PLAYER_DOMAIN, "slot:" + index);
    }

    private boolean coversPlayerKey(ResourceKey key) {
        return key.equals(scope.lockBindings().get(key)) && scope.possibleEffects().contains(key);
    }

    Set<ResourceKey> affectedResources() {
        // A legacy permit is refused before dispatch. Never treat its missing scope as a read-only grant.
        return scope == null ? Collections.singleton(target.resourceKey()) : scope.possibleEffects();
    }

    /** Only after full confirmation may unchanged backpack slots be excluded from the report. */
    Set<ResourceKey> confirmedResources(List<SlotSnapshot> before, List<SlotSnapshot> after) {
        if (!SlotDeltaVerifier.completeInventory(before) || !SlotDeltaVerifier.completeInventory(after)) {
            return affectedResources();
        }
        Set<ResourceKey> result = new LinkedHashSet<>(affectedResources());
        for (SlotSnapshot slot : before) {
            if (after.contains(slot)) result.remove(playerSlot(slot.slotIndex()));
        }
        return result;
    }

    static int parseInt(String raw, int fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
