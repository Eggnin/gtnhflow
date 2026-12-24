package com.gtnhflow.feature.crafting;

import static java.util.Collections.emptyMap;
import static java.util.Collections.singletonMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.feature.crafting.core.executor.MachineCycle;
import com.gtnhflow.feature.crafting.core.executor.MachineCycle.Phase;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan;

class MachineCycleTest extends MachineFixture {

    private MachineCycle begin(TargetRef machine, TargetRef out) {
        plugin.bindMachine(machine, machine == root ? ports : emptyMap(), now);
        CraftPlan.Stage stage = plan(machine).stages.get(0);
        inventory(out, SlotSnapshot.empty(1));
        return new MachineCycle(stage, id, generation, out, 1, this, now, now + 100);
    }

    private ActionRequest load(MachineCycle cycle, TargetRef target) {
        ActionRequest move = transfer("load", target, true);
        inventory(target, SlotSnapshot.empty(0));
        cycle.expect(move, iron, 2, 0, this, now);
        return move;
    }

    @Test
    void singleMachineNeedsStartIdleProductAndPickupReceipt() {
        runBatch(single, single, single, 4);
    }

    @Test
    void controllerUsesOnlyAssignedBusesAndObservesController() {
        runBatch(root, input, output, 1);
    }

    private void runBatch(TargetRef machine, TargetRef in, TargetRef out, int model) {
        MachineCycle cycle = begin(machine, out);
        ActionRequest action = load(cycle, in);
        assertTrue(
            plugin.rejectionReason(action)
                .isPresent());
        cycle.settle(receipt(action, 0, ActionOutcomeState.PENDING));
        assertTrue(cycle.awaitingReceipt());
        assertEquals(singletonMap(iron, 2L), cycle.remaining());
        assertThrows(IllegalStateException.class, () -> load(cycle, in));
        cycle.settle(receipt(action, 2, ActionOutcomeState.CONFIRMED));
        cycle.settle(receipt(action, 2, ActionOutcomeState.CONFIRMED));
        assertTrue(
            cycle.remaining()
                .isEmpty());
        assertEquals(Phase.WAITING_FOR_START, cycle.phase());
        now += 10;
        cycle.observe(this, now);
        assertEquals(Phase.WAITING_FOR_START, cycle.phase());
        observe(machine, model, true, true);
        cycle.observe(this, now);
        assertEquals(Phase.RUNNING, cycle.phase());
        now++;
        observe(machine, model, true, false);
        cycle.observe(this, now);
        assertEquals(Phase.COLLECTING, cycle.phase());
        assertEquals(0, cycle.received());
        inventory(out, SlotSnapshot.occupied(1, plate, 1));
        ActionRequest take = transfer("take", out, false);
        cycle.expect(take, plate, 1, 1, this, now);
        assertEquals(0, cycle.received());
        cycle.settle(receipt(take, 1, ActionOutcomeState.CONFIRMED));
        cycle.settle(receipt(take, 1, ActionOutcomeState.CONFIRMED));
        assertEquals(Phase.COMPLETE, cycle.phase());
        assertEquals(1, cycle.received());
    }

    @Test
    void unrelatedExistingOutputNeverBelongsToTheNewOrder() {
        plugin.bindMachine(root, ports, now);
        CraftPlan.Stage stage = plan(root).stages.get(0);
        inventory(output, SlotSnapshot.occupied(1, plate, 1));
        assertThrows(
            IllegalStateException.class,
            () -> new MachineCycle(stage, id, generation, output, 1, this, now, now + 100));
    }

    @Test
    void adjacentBusCannotStandInForTheBoundInput() {
        MachineCycle cycle = begin(root, output);
        TargetRef other = target(-1, 1, "container");
        observe(other, 2, true, false);
        assertThrows(IllegalStateException.class, () -> load(cycle, other));
        assertEquals(Phase.STOPPED, cycle.phase());
    }

    @Test
    void unknownReceiptAndLateConfirmationNeverAdvance() {
        MachineCycle cycle = begin(root, output);
        ActionRequest move = load(cycle, input);
        cycle.settle(receipt(move, 0, ActionOutcomeState.UNKNOWN));
        cycle.settle(receipt(move, 2, ActionOutcomeState.CONFIRMED));
        assertEquals(Phase.UNKNOWN, cycle.phase());
        assertEquals(singletonMap(iron, 2L), cycle.remaining());
        assertThrows(IllegalStateException.class, () -> load(cycle, input));
    }

    @Test
    void partialReceiptDoesNotAuthorizeAutomaticTopUp() {
        MachineCycle cycle = begin(root, output);
        cycle.settle(receipt(load(cycle, input), 1, ActionOutcomeState.CONFIRMED));
        assertEquals(Phase.UNKNOWN, cycle.phase());
        assertThrows(IllegalStateException.class, () -> load(cycle, input));
    }

    @Test
    void pendingDeadlineFreezesInsteadOfResending() {
        MachineCycle cycle = begin(root, output);
        ActionRequest move = load(cycle, input);
        now += 100;
        assertThrows(IllegalStateException.class, () -> cycle.observe(this, now));
        cycle.settle(receipt(move, 2, ActionOutcomeState.CONFIRMED));
        assertEquals(Phase.UNKNOWN, cycle.phase());
    }

    @Test
    void elapsedRecipeTimeWithoutRunningEvidenceDoesNotProduceAnything() {
        MachineCycle cycle = begin(root, output);
        cycle.settle(receipt(load(cycle, input), 2, ActionOutcomeState.CONFIRMED));
        now += 100;
        assertThrows(IllegalStateException.class, () -> cycle.observe(this, now));
        assertEquals(Phase.STOPPED, cycle.phase());
        assertEquals(0, cycle.received());
    }

    @Test
    void disabledWhileWaitingStopsCollection() {
        MachineCycle cycle = begin(root, output);
        cycle.settle(receipt(load(cycle, input), 2, ActionOutcomeState.CONFIRMED));
        now++;
        observe(root, 1, true, true);
        cycle.observe(this, now);
        now++;
        observe(root, 1, false, false);
        assertThrows(IllegalStateException.class, () -> cycle.observe(this, now));
        assertEquals(Phase.STOPPED, cycle.phase());
    }
}
