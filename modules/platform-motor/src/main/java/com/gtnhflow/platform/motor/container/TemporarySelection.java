package com.gtnhflow.platform.motor.container;

import java.util.List;

import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.MotorPlayerController;

/** Selection only. No replacement stack, simulated key, click or retained permit. */
final class TemporarySelection {
    private SessionId session;
    private TaskId owner;
    private TaskGeneration generation;
    private int original, temporary;

    private boolean owns(AtomicCommand command, int current) {
        return command.target.sessionId().equals(session) && command.taskId.equals(owner)
            && command.generation.equals(generation) && current == temporary;
    }

    boolean allowed(AtomicCommand command, MotorPlayerController player) {
        int from = AtomicCommand.parseInt(command.parameters.get("selectedBefore"), -1);
        int to = AtomicCommand.parseInt(command.parameters.get(MotorParameterKeys.HOTBAR_SLOT), -1);
        String mode = command.parameters.get("selectionMode");
        List<SlotSnapshot> bag = player.readPlayerInventorySlots();
        if (from < 0 || from >= 9 || to < 0 || to >= 9 || from == to || player.selectedHotbarSlot() != from
            || !SlotDeltaVerifier.completeInventory(bag) || player.currentOpenWindowId() != 0
            || !SlotSnapshot.empty(0).equals(player.readCursorSlot())) return false;
        if ("restore".equals(mode)) return owns(command, from) && to == original && bag.contains(SlotSnapshot.empty(from));
        return "empty".equals(mode) && bag.contains(SlotSnapshot.empty(to)) && !bag.contains(SlotSnapshot.empty(from));
    }

    boolean apply(AtomicCommand command, MotorPlayerController player) {
        int from = player.selectedHotbarSlot();
        int to = AtomicCommand.parseInt(command.parameters.get(MotorParameterKeys.HOTBAR_SLOT), -1);
        List<SlotSnapshot> before = player.readPlayerInventorySlots();
        player.sendSelectHotbarSlot(to);
        if (player.selectedHotbarSlot() != to || !SlotDeltaVerifier.sameSlots(before, player.readPlayerInventorySlots())) {
            clear();
            return false;
        }
        if (!owns(command, from)) original = from;
        temporary = to;
        session = command.target.sessionId();
        generation = command.generation;
        owner = "restore".equals(command.parameters.get("selectionMode")) ? null : command.taskId;
        return true;
    }

    void revoke(SessionId session, TaskId id, TaskGeneration generation) {
        if (session.equals(this.session) && id.equals(owner) && generation.equals(this.generation)) clear();
    }

    void clear() { owner = null; }
}
