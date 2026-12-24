package com.gtnhflow.bootstrap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.task.FlowTask;
import com.gtnhflow.api.publicapi.task.TaskExecutionView;

/** Test intent producer using only the public task API, including the window returned by the previous action. */
final class WindowTask implements FlowTask {

    static final String PLUGIN = "window-test";
    static final long MAX_AGE_MS = 5000L;

    final List<ActionOutcome> outcomes = new ArrayList<>();
    final List<GateCheck> checks = new ArrayList<>();
    private final TaskId id;
    private final TargetRef target;
    private final StorageWithdrawalRequest withdrawal;
    int sourceSlot;
    boolean shift;

    WindowTask(String name, TargetRef target) {
        id = new TaskId(name);
        this.target = target;
        withdrawal = null;
    }

    WindowTask(String name, StorageWithdrawalRequest request) {
        id = new TaskId(name);
        target = request.targetRef();
        withdrawal = request;
        shift = true;
    }

    /** This test receiver only shifts a unique whole stack from a confirmed window. */
    private int syncedSource(TaskExecutionView view) {
        ContainerInventorySnapshot sync = view.perception()
            .latestInventory(target, TelemetrySource.CONTAINER_SYNC)
            .orElseThrow(() -> new IllegalStateException("No window baseline"));
        return withdrawal.uniqueWholeStackSlot(sync, view.nowMonotonicNanos(), MAX_AGE_MS)
            .orElseThrow(() -> new IllegalStateException("No unique trusted source stack"));
    }

    @Override
    public TaskId taskId() {
        return id;
    }

    @Override
    public String pluginId() {
        return PLUGIN;
    }

    @Override
    public String title() {
        return id.value();
    }

    @Override
    public Set<ResourceKey> declaredResources() {
        return Collections.singleton(target.resourceKey());
    }

    @Override
    public List<GateCheck> gateChecks() {
        return Collections.unmodifiableList(checks);
    }

    @Override
    public Optional<ActionRequest> nextAction(TaskExecutionView view) {
        if (!view.lastOutcome()
            .isPresent()) {
            return request(
                view,
                "open",
                ActionKind.OPEN_CONTAINER,
                AccessCapability.OPEN,
                null,
                Collections.singletonMap("expectedContainerType", "net.minecraft.inventory.ContainerChest"));
        }
        ActionOutcome previous = view.lastOutcome()
            .get();
        outcomes.add(previous);
        if (previous.state() != ActionOutcomeState.CONFIRMED || outcomes.size() == (shift ? 3 : 4)) {
            return Optional.empty();
        }
        ContainerSessionId window = previous.containerSessionId()
            .orElseThrow(() -> new AssertionError("Missing confirmed window for " + previous.actionId()));
        if (outcomes.size() == (shift ? 2 : 3)) {
            return request(
                view,
                "close",
                ActionKind.CLOSE_CONTAINER,
                AccessCapability.OPEN,
                window,
                Collections.emptyMap());
        }
        boolean pickup = outcomes.size() == 1;
        if (pickup && withdrawal != null) sourceSlot = syncedSource(view);
        Map<String, String> params = new LinkedHashMap<>();
        params.put("operationDirection", shift ? "SHIFT_TRANSFER" : pickup ? "PICKUP_TO_CURSOR" : "PLACE_FROM_CURSOR");
        params.put(pickup ? "sourceSlot" : "targetSlot", pickup ? String.valueOf(sourceSlot) : "0");
        params.put("clickMode", shift ? "1" : "0");
        params.put(
            "expectedItemRegistry",
            withdrawal == null ? "minecraft:iron_ingot"
                : withdrawal.itemKey()
                    .registryName());
        params.put("expectedDeltaUnits", withdrawal == null ? "1" : Long.toString(withdrawal.quantity()));
        return request(
            view,
            pickup ? "pickup" : "place",
            ActionKind.CONTAINER_CLICK,
            AccessCapability.EXTRACT,
            window,
            params);
    }

    private Optional<ActionRequest> request(TaskExecutionView view, String step, ActionKind kind,
        AccessCapability access, ContainerSessionId window, Map<String, String> parameters) {
        EvidenceRequirement evidence = kind == ActionKind.CONTAINER_CLICK
            ? new EvidenceRequirement(Collections.emptySet(), MAX_AGE_MS, TelemetrySource.CONTAINER_SYNC, false)
            : EvidenceRequirement.NONE;
        return Optional.of(
            new ActionRequest(
                new ActionId(id.value() + "-" + step),
                id,
                view.generation(),
                new StepId(step),
                PLUGIN,
                kind,
                kind.requiredExecutionMode(),
                target,
                access,
                window,
                evidence,
                declaredResources(),
                parameters,
                0));
    }
}
