package com.gtnhflow.feature.crafting.core.executor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateCheckContext;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.gate.GateReason;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.task.FlowTask;
import com.gtnhflow.api.publicapi.task.TaskExecutionView;
import com.gtnhflow.api.publicapi.task.Withdrawal;
import com.gtnhflow.api.publicapi.task.WithdrawalService;
import com.gtnhflow.feature.crafting.core.multiblock.MachineStation;

/** Serial preparation, standalone or the first part of a longer task. Physical transfers belong to the host. */
public final class PreparationTask implements FlowTask {
    private final TaskId id;
    private final String plugin;
    private final List<SupplyPlan.Line> lines;
    private final WithdrawalService service;
    private final Set<MachineStation> stations;
    private final Set<ResourceKey> resources;
    private Withdrawal current;
    private int index;
    private boolean stopped;
    private long handoff;
    private final Map<SupplyPlan.Line, Map<Integer, Long>> receipts = new LinkedHashMap<>();

    public PreparationTask(TaskId id, String plugin, List<SupplyPlan.Line> lines,
        WithdrawalService service, Set<MachineStation> stations) {
        if (lines.isEmpty()) throw new IllegalArgumentException("备料清单为空");
        this.id = id;
        this.plugin = plugin;
        this.lines = Collections.unmodifiableList(new ArrayList<>(lines));
        this.service = service;
        this.stations = Collections.unmodifiableSet(new LinkedHashSet<>(stations));
        Set<ResourceKey> keys = new LinkedHashSet<>();
        lines.forEach(line -> keys.add(line.request.targetRef().resourceKey()));
        resources = Collections.unmodifiableSet(keys);
    }

    public TaskId taskId() { return id; }
    public String pluginId() { return plugin; }
    public String title() { return "自动合成 · 按量备料"; }
    public Set<ResourceKey> declaredResources() { return resources; }
    public boolean complete() { return index == lines.size(); }
    boolean needsEmptyHand() {
        return current == null && !complete() && lines.get(index).port.kind() != StoragePort.Kind.HANDHELD;
    }

    Map<SupplyPlan.Line, Map<Integer, Long>> receipts() { return Collections.unmodifiableMap(receipts); }
    public boolean owns(ActionRequest action) { return !stopped && current != null && current.expects(action); }

    public String activity() {
        if (complete()) return "备料完成";
        long count = current == null ? 0 : current.delivered();
        return "备料中 " + (index + 1) + "/" + lines.size() + "，本项已取 " + count + "/" + lines.get(index).request.quantity();
    }

    public List<GateCheck> gateChecks() {
        List<GateCheck> checks = new ArrayList<>();
        if (current != null) checks.addAll(current.gateChecks());
        if (!stations.isEmpty()) checks.add(new VerifyMachines());
        return Collections.unmodifiableList(checks);
    }

    public OptionalLong passiveWaitDeadlineNanos() {
        if (!stopped && handoff != 0) return OptionalLong.of(handoff);
        return current == null || stopped ? OptionalLong.empty() : current.passiveWaitDeadlineNanos();
    }

    public Optional<ActionRequest> nextAction(TaskExecutionView view) {
        if (stopped) return Optional.empty();
        stopped = true;
        handoff = 0;
        while (!complete()) {
            SupplyPlan.Line line = lines.get(index);
            if (current == null) {
                current = line.direct() && !line.targets.isEmpty()
                    ? service.direct(id, SupplyPlan.refresh(view.perception(), line), line.mergeable)
                    : service.take(id, SupplyPlan.refresh(view.perception(), line), line.targets);
            } else if (view.lastOutcome().filter(r -> r.state() == ActionOutcomeState.UNKNOWN).isPresent()) {
                return Optional.empty();
            }
            Optional<ActionRequest> next = current.nextAction(view);
            if (next.isPresent() || current.passiveWaitDeadlineNanos().isPresent()) {
                stopped = false;
                return next;
            }
            if (!view.lastOutcome().filter(r -> r.state() == ActionOutcomeState.CONFIRMED).isPresent()) {
                return Optional.empty();
            }
            if (current.delivered() != line.request.quantity()) throw new IllegalStateException("备料未收齐");
            if (line.direct()) receipts.put(line, current.receivedSlots());
            current = null;
            index++;
            if (!complete()) {
                // Give the parent a dispatch boundary between a portable window and a physical target.
                stopped = false;
                handoff = view.nowMonotonicNanos() + 5_000_000_000L;
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private final class VerifyMachines implements GateCheck {
        public String pluginId() { return plugin; }
        public String ruleId() { return "bound_machines"; }

        public GateDecision evaluate(GateCheckContext context) {
            if (context.request().actionKind() != ActionKind.CLOSE_CONTAINER) {
                for (MachineStation station : stations) {
                    try {
                        station.verify(context.perception(), context.nowMonotonicNanos(), true);
                    } catch (IllegalStateException invalid) {
                        return GateDecision.reject(GateId.G05, Collections.emptyList(),
                            new GateReason(GateId.G05, plugin + ".MACHINE_UNAVAILABLE", invalid.getMessage(),
                                Collections.singletonMap("controller", station.controller.position().toString())));
                    }
                }
            }
            return GateDecision.allow(GateId.G05, Collections.emptyList());
        }
    }

}
