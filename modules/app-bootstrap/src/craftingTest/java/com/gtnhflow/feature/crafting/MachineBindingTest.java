package com.gtnhflow.feature.crafting;

import static java.util.Collections.emptyMap;
import static java.util.Collections.singletonMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.feature.crafting.core.multiblock.BindingProfile;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Role;
import com.gtnhflow.feature.crafting.core.multiblock.MachineCatalog;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan;
import com.gtnhflow.feature.crafting.core.planner.CraftingPlanner;
import com.gtnhflow.feature.crafting.core.planner.Recipe;

class MachineBindingTest extends MachineFixture {

    @Test
    void nativeMachineRecipeNeverUsesAnonymousStationEvenWhenItMatches() {
        Recipe row = Recipe.machine("native", recipe.output, 1, recipe.inputs, press, 1, false, true);
        CraftingPlanner planner = new CraftingPlanner(java.util.Collections.singletonList(row));
        CraftPlan plan = planner.plan(recipe.output, 1, emptyMap(), policy, 100);
        assertEquals(CraftPlan.Status.BLOCKED, plan.root.status);
        assertTrue(
            plan.root.candidates.get(0).reasons.get(0)
                .contains("绑定"));
    }

    @Test
    void neverRollsBackToOlderControllerEvidence() {
        plugin.bindMachine(root, ports, now);
        now--;
        observe(root, 1, true, false);
        now++;
        assertThrows(IllegalStateException.class, () -> plan(root));
    }

    @Test
    void persistsOnlyPlayerSelectionAndPreservesOtherKeys() {
        write(
            new ConfigSnapshot(
                1,
                ConfigScope.PLUGIN_PROFILE,
                profile,
                plugin.pluginId(),
                singletonMap("other", "keep")));
        MachineBinding binding = plugin.bindMachine(root, ports, now);
        ports.clear();
        assertEquals(2, binding.ports.size());
        assertThrows(UnsupportedOperationException.class, () -> binding.ports.clear());
        plugin.onDisable();
        plugin.onEnable(this);
        assertEquals(
            Role.ITEM_IN,
            plugin.machines()
                .get(root.position()).ports.get(input.position()).role);
        assertEquals(
            "keep",
            profiles.get(profile)
                .entries()
                .get("other"));
        assertFalse(
            profiles.get(profile)
                .entries()
                .toString()
                .contains(session.value()));
        assertTrue(
            new BindingProfile(this, plugin.pluginId(), profile, new DimensionId(2)).bindings()
                .isEmpty());
        session = new SessionId("other-session");
        profile = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "other-save", "player");
        assertTrue(
            plugin.machines()
                .isEmpty());
    }

    @Test
    void singleMachineSelectionAndUnbindInvalidatePriorPlan() {
        plugin.bindMachine(single, emptyMap(), now);
        CraftPlan plan = plan(single);
        assertTrue(plan.ready());
        assertEquals(single, plan.stages.get(0).station.get().controller);
        plugin.unbindMachine(single.position());
        assertThrows(IllegalStateException.class, () -> plugin.submitPreparation(plan, now));
        assertThrows(IllegalStateException.class, () -> plan(single));
    }

    @Test
    void unboundOrPartialControllerNeverAdoptsNearbyPorts() {
        assertThrows(IllegalStateException.class, () -> plan(root));
        assertThrows(IllegalArgumentException.class, () -> plugin.bindMachine(root, emptyMap(), now));
        assertThrows(
            IllegalArgumentException.class,
            () -> plugin.bindMachine(root, singletonMap(input, Role.ITEM_IN), now));
        assertTrue(
            plugin.machines()
                .isEmpty());
    }

    @Test
    void checksAllRolesAndRequiresAppropriatePortsForTheRecipe() {
        TargetRef fluidInput = target(-1, 1, "container");
        TargetRef fluidOutput = target(-2, 1, "container");
        observe(fluidInput, 6, true, false);
        observe(fluidOutput, 5, true, false);
        ports.put(fluidInput, Role.FLUID_IN);
        ports.put(fluidOutput, Role.FLUID_OUT);
        plugin.bindMachine(root, ports, now);
        assertEquals(4, plan(root).stages.get(0).station.get().binding.ports.size());
        observations.remove(fluidInput.position());
        assertThrows(IllegalStateException.class, () -> plan(root));
        observe(fluidInput, 6, true, false);
        ports.remove(input);
        plugin.bindMachine(root, ports, now);
        assertEquals(CraftPlan.Status.BLOCKED, plan(root).root.status);
    }

    @Test
    void rejectsWrongRoleOutsideEnvelopeAndConflictingOwnership() {
        Map<TargetRef, Role> wrong = new LinkedHashMap<>(ports);
        wrong.put(output, Role.FLUID_OUT);
        assertThrows(IllegalStateException.class, () -> plugin.bindMachine(root, wrong, now));
        TargetRef far = target(Integer.MIN_VALUE, 1, "container");
        observe(far, 3, true, false);
        wrong.remove(output);
        wrong.put(far, Role.ITEM_OUT);
        assertThrows(IllegalArgumentException.class, () -> plugin.bindMachine(root, wrong, now));
        plugin.bindMachine(root, ports, now);
        TargetRef neighbor = target(-1, 1, "machine");
        observe(neighbor, 1, true, false);
        assertThrows(IllegalArgumentException.class, () -> plugin.bindMachine(neighbor, ports, now));
        assertEquals(
            1,
            plugin.machines()
                .size());
    }

    @Test
    void replacedSameModelNeedsExplicitRebinding() {
        plugin.bindMachine(root, ports, now);
        CraftPlan prior = plan(root);
        TargetRef replacement = target(1, 2, "container");
        observe(replacement, 2, true, false);
        assertThrows(IllegalStateException.class, () -> plugin.submitPreparation(prior, now));
        assertThrows(IllegalStateException.class, () -> plan(root));
        ports.remove(input);
        ports.put(replacement, Role.ITEM_IN);
        plugin.bindMachine(root, ports, now);
        assertTrue(plan(root).ready());
    }

    @Test
    void rejectsModelChangeMissingEvidenceAndStaleRead() {
        plugin.bindMachine(root, ports, now);
        observe(output, 5, true, false);
        assertThrows(IllegalStateException.class, () -> plan(root));
        observe(output, 0, true, false);
        assertThrows(IllegalStateException.class, () -> plan(root));
        observe(output, 3, true, false);
        now += 501_000_000L;
        assertThrows(IllegalStateException.class, () -> plan(root));
        assertTrue(codes.contains("MACHINE_REJECTED"));
    }

    @Test
    void rejectsStaleOrConflictingEvenWhenTheLastKnownValueWasHealthy() {
        plugin.bindMachine(root, ports, now);
        flags.put("hasProblems", EvidenceValue.stale("false", "old"));
        observe(root, 1, true, false);
        assertThrows(IllegalStateException.class, () -> plan(root));
        flags.put("hasProblems", EvidenceValue.conflicting("two reports"));
        observe(root, 1, true, false);
        assertThrows(IllegalStateException.class, () -> plan(root));
        flags.remove("hasProblems");
        observe(root, 1, true, false);
        assertThrows(IllegalStateException.class, () -> plan(root));
    }

    @Test
    void reportsObservedCauseAndCoordinatesOnly() {
        plugin.bindMachine(root, ports, now);
        observe(root, 1, false, false);
        String disabled = assertThrows(IllegalStateException.class, () -> plan(root)).getMessage();
        assertTrue(disabled.contains("机器已停用"));
        assertTrue(
            disabled.contains(
                root.position()
                    .toString()));
        assertFalse(disabled.contains("软锤"));
        assertFault("hasProblems", "维护");
        assertFault("incompleteStructure", "未成型");
        assertFault("blockedSteamVent", "排气堵塞");
        assertFault("stuttering", "储能不足");
    }

    private void assertFault(String field, String text) {
        flags.put(field, EvidenceValue.known("true"));
        observe(root, 1, true, false);
        String reason = assertThrows(IllegalStateException.class, () -> plan(root)).getMessage();
        assertTrue(reason.contains(text), reason);
        flags.put(field, EvidenceValue.known("false"));
    }

    @Test
    void missingVoltageOrWeakMachineCannotBorrowAnonymousCapability() {
        plugin.bindMachine(root, ports, now);
        models.put(1, new MachineCatalog.Model(Role.CONTROLLER, null, 3, 2));
        assertThrows(IllegalStateException.class, () -> plan(root));
        models.put(1, new MachineCatalog.Model(Role.CONTROLLER, new Recipe.Requirement("press", 8, 0, false), 3, 2));
        assertEquals(CraftPlan.Status.BLOCKED, plan(root).root.status);
    }

    @Test
    void g05RevalidatesEveryBoundPartBeforeWithdrawal() {
        plugin.bindMachine(root, ports, now);
        stock = new com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot(
            stock.targetRef(),
            stamp(com.gtnhflow.api.publicapi.model.TelemetrySource.HOLO_CACHE),
            false,
            stock.itemSlots(),
            java.util.Collections.emptyList());
        windows.put(
            stock.targetRef()
                .position(),
            stock);
        plugin.submitPreparation(plan(root), now);
        request = task.nextAction(this)
            .get();
        assertTrue(
            task.gateChecks()
                .get(1)
                .evaluate(this)
                .isAllowed());
        live.remove(output.position());
        GateDecision decision = task.gateChecks()
            .get(1)
            .evaluate(this);
        assertEquals(GateId.G05, decision.decidedAtGate());
        assertFalse(decision.isAllowed());
        assertTrue(
            decision.reason()
                .get()
                .message()
                .contains(
                    output.position()
                        .toString()));
    }

    @Test
    void anonymousPreviewCannotAuthorizeAConfiguredPlugin() {
        CraftPlan draft = plugin.preview(recipe.output, 1, policy, 100, now);
        assertTrue(draft.ready());
        assertThrows(IllegalStateException.class, () -> plugin.submitPreparation(draft, now));
        assertTrue(codes.contains("MACHINE_UNBOUND"));
    }
}
