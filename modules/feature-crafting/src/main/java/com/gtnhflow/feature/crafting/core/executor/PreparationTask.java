package com.gtnhflow.feature.crafting.core.executor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateCheckContext;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.gate.GateReason;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.task.FlowTask;
import com.gtnhflow.api.publicapi.task.TaskExecutionView;
import com.gtnhflow.feature.crafting.core.multiblock.MachineStation;

/**
 * Serial whole-stack preparation. Only the kernel may dispatch these intents. Finishing this task
 * means materials were collected, never that the requested output was crafted.
 */
public final class PreparationTask implements FlowTask {

    private final TaskId id = new TaskId(UUID.randomUUID().toString());
    private final String plugin;
    private final List<StorageWithdrawalRequest> withdrawals;
    private final Set<ResourceKey> resources;
    private final Map<String, String> opening;
    private final long maxAgeMs;
    private final Set<MachineStation> stations;

    private int index;
    private ActionRequest pending;
    private ContainerSessionId window;
    private SnapshotStamp baseline;
    private long sentAt;
    private boolean stopped;

    public PreparationTask(String plugin, List<StorageWithdrawalRequest> withdrawals, Map<String, String> opening,
        long maxAgeMs) {
        this(plugin, withdrawals, opening, maxAgeMs, Collections.emptySet());
    }

    public PreparationTask(String plugin, List<StorageWithdrawalRequest> withdrawals, Map<String, String> opening,
        long maxAgeMs, Set<MachineStation> stations) {
        this.stations = Collections.unmodifiableSet(new LinkedHashSet<>(stations));
        if (withdrawals.isEmpty() || maxAgeMs <= 0) throw new IllegalArgumentException("缺少备料清单或时效");
        this.plugin = plugin;
        this.withdrawals = Collections.unmodifiableList(new ArrayList<>(withdrawals));
        this.opening = Collections.unmodifiableMap(new LinkedHashMap<>(opening));
        this.maxAgeMs = maxAgeMs;
        Set<ResourceKey> keys = new LinkedHashSet<>();
        for (StorageWithdrawalRequest entry : withdrawals) keys.add(entry.targetRef().resourceKey());
        resources = Collections.unmodifiableSet(keys);
    }

    @Override
    public TaskId taskId() {
        return id;
    }

    @Override
    public String pluginId() {
        return plugin;
    }

    @Override
    public String title() {
        return "自动合成 · 整堆备料";
    }

    @Override
    public Set<ResourceKey> declaredResources() {
        return resources;
    }

    @Override
    public List<GateCheck> gateChecks() {
        List<GateCheck> checks = new ArrayList<>();
        checks.add(new VerifySource(stopped ? null : pending, withdrawals.get(Math.min(index, withdrawals.size() - 1)), baseline));
        if (!stations.isEmpty()) checks.add(new VerifyMachines());
        return Collections.unmodifiableList(checks);
    }

    @Override
    public Optional<ActionRequest> nextAction(TaskExecutionView view) {
        if (stopped) return Optional.empty();
        if (!view.sessionId().equals(withdrawals.get(index).targetRef().sessionId())) {
            throw stop("备料会话已变化");
        }
        if (pending == null) {
            if (view.lastOutcome().isPresent()) throw stop("备料开始前出现未知回执");
            return open(view);
        }
        // The kernel holds PENDING and UNKNOWN outside scheduling. Empty on an unsettled action
        // would otherwise be interpreted as success by the scheduler.
        ActionOutcome outcome = view.lastOutcome().orElseThrow(() -> stop("缺少上一步回执，停止备料"));
        if (!outcome.actionId().equals(pending.actionId())) throw stop("回执与当前备料动作不匹配");
        switch (outcome.state()) {
            case NOT_SENT:
            case REJECTED:
            case UNKNOWN:
                stopped = true;
                return Optional.empty();
            case PENDING:
                throw stop("上一步仍在等待回执");
            case CONFIRMED:
                return advance(view, outcome);
            default:
                throw stop("未知备料状态");
        }
    }

    private Optional<ActionRequest> advance(TaskExecutionView view, ActionOutcome outcome) {
        StorageWithdrawalRequest current = withdrawals.get(index);
        switch (pending.actionKind()) {
            case OPEN_CONTAINER:
                window = outcome.containerSessionId().orElseThrow(() -> stop("缺少服务端窗口身份"));
                if (!window.taskId().equals(id) || !window.targetRef().equals(current.targetRef())) {
                    throw stop("开窗目标已变化");
                }
                return transfer(view);
            case CONTAINER_CLICK:
                if (!outcome.containerSessionId().equals(Optional.of(window))
                    || outcome.verifiedUnits() != current.quantity()
                    || !outcome.affectedResources().contains(current.targetRef().resourceKey())) {
                    throw stop("备料数量、来源或窗口不符，须核对库存");
                }
                if (index + 1 < withdrawals.size() && withdrawals.get(index + 1).targetRef().equals(current.targetRef())) {
                    index++;
                    return transfer(view);
                }
                return request(view, ActionKind.CLOSE_CONTAINER, Collections.emptyMap());
            case CLOSE_CONTAINER:
                window = null;
                if (++index < withdrawals.size()) return open(view);
                stopped = true;
                return Optional.empty();
            default:
                throw stop("未支持的备料动作");
        }
    }

    private IllegalStateException stop(String reason) {
        stopped = true;
        return new IllegalStateException(reason);
    }

    private Optional<ActionRequest> open(TaskExecutionView view) {
        baseline = withdrawals.get(index).stamp();
        return request(view, ActionKind.OPEN_CONTAINER, opening);
    }

    private Optional<ActionRequest> transfer(TaskExecutionView view) {
        StorageWithdrawalRequest selection = withdrawals.get(index);
        ContainerInventorySnapshot sync = view.perception()
            .latestInventory(selection.targetRef(), TelemetrySource.CONTAINER_SYNC)
            .orElseThrow(() -> stop("缺少开窗后的可信库存同步"));
        if (sync.stamp().capturedAtMonotonicNanos() < sentAt || sync.stamp().version() <= baseline.version()) {
            throw stop("未取得新一轮库存同步，停止备料");
        }
        int slot = selection.uniqueWholeStackSlot(sync, view.nowMonotonicNanos(), maxAgeMs)
            .orElseThrow(() -> stop("找不到唯一匹配的整堆来源"));
        baseline = sync.stamp();
        Map<String, String> params = new LinkedHashMap<>();
        params.put("operationDirection", "SHIFT_TRANSFER");
        params.put("clickMode", "1");
        params.put("sourceSlot", Integer.toString(slot));
        ItemKey item = selection.itemKey();
        params.put("expectedItemRegistry", item.registryName());
        params.put("expectedItemMeta", Integer.toString(item.meta()));
        item.equivalenceNbt().ifPresent(tag -> {
            params.put("expectedItemNbtHash", tag.canonicalHash());
            params.put("expectedItemNbtPayload", tag.canonicalPayload());
        });
        params.put("expectedDeltaUnits", Long.toString(selection.quantity()));
        return request(view, ActionKind.CONTAINER_CLICK, params);
    }

    private Optional<ActionRequest> request(TaskExecutionView view, ActionKind kind, Map<String, String> params) {
        TargetRef target = withdrawals.get(index).targetRef();
        String step = index + "-" + kind.name();
        TelemetrySource minimum = kind == ActionKind.CONTAINER_CLICK ? TelemetrySource.CONTAINER_SYNC
            : baseline.telemetrySource();
        EvidenceRequirement evidence = kind == ActionKind.CLOSE_CONTAINER ? EvidenceRequirement.NONE
            : new EvidenceRequirement(Collections.emptySet(), maxAgeMs, minimum, false);
        sentAt = view.nowMonotonicNanos();
        pending = new ActionRequest(new ActionId(id.value() + "-" + step), id, view.generation(), new StepId(step),
            plugin, kind, kind.requiredExecutionMode(), target,
            kind == ActionKind.CONTAINER_CLICK ? AccessCapability.EXTRACT : AccessCapability.OPEN,
            window, evidence, Collections.singleton(target.resourceKey()), params, 0L);
        return Optional.of(pending);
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

    private final class VerifySource implements GateCheck {
        private final ActionRequest expected;
        private final StorageWithdrawalRequest selection;
        private final SnapshotStamp stamp;

        VerifySource(ActionRequest expected, StorageWithdrawalRequest selection, SnapshotStamp stamp) {
            this.expected = expected;
            this.selection = selection;
            this.stamp = stamp;
        }

        @Override
        public String pluginId() {
            return plugin;
        }

        @Override
        public String ruleId() {
            return "reserved_source";
        }

        @Override
        public GateDecision evaluate(GateCheckContext context) {
            ActionRequest request = context.request();
            boolean valid = request.equals(expected);
            if (valid && request.actionKind() != ActionKind.CLOSE_CONTAINER) {
                ContainerInventorySnapshot sync = context.perception()
                    .latestInventory(request.targetRef(), stamp.telemetrySource()).orElse(null);
                if (request.actionKind() == ActionKind.OPEN_CONTAINER) {
                    valid = selection.matchesSelection(sync, context.nowMonotonicNanos(), maxAgeMs)
                        && context.perception().evaluateSpatialAccess(request.targetRef(), AccessCapability.EXTRACT).allowed();
                } else {
                    OptionalInt slot = selection.uniqueWholeStackSlot(sync, context.nowMonotonicNanos(), maxAgeMs);
                    valid = slot.isPresent() && stamp.equals(sync.stamp())
                        && Integer.toString(slot.getAsInt()).equals(request.parameters().get("sourceSlot"));
                }
            }
            if (valid) return GateDecision.allow(GateId.G05, Collections.emptyList());
            return GateDecision.reject(GateId.G05, Collections.emptyList(),
                new GateReason(GateId.G05, plugin + ".SOURCE_CHANGED", "原料来源已变化，请重新核对",
                    Collections.singletonMap("target", request.targetRef().position().toString())));
        }
    }
}
