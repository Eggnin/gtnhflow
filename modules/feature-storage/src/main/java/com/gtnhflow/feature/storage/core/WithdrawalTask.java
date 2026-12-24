package com.gtnhflow.feature.storage.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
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
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.VerifiedWindow;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.TaskExecutionView;

/** One selected source, one outstanding request. Only a verified backpack increase reduces the amount due. */
public final class WithdrawalTask implements StorageTask {

    public static final String PLUGIN = "storage";
    public static final long DISPLAY_AGE_MS = 120_000;
    private static final long SYNC_AGE_MS = 5_000;
    private final TaskId id = new TaskId("take-" + UUID.randomUUID());
    private final StorageWithdrawalRequest selection;
    private final StoragePort port;
    private final TargetRef target;
    private final Map<String, String> opening;
    private long remaining;
    private long held;
    private long portion;
    private int source;
    private int destination;
    private int sequence;
    private long sentAt;
    private ContainerSessionId window;
    private SnapshotStamp stamp;
    private ActionRequest pending;
    private Click click;
    private long expected;
    private long waitUntil;
    private int input;

    private enum Click {
        SHIFT_TRANSFER,
        PICKUP_HALF,
        PICKUP_TO_CURSOR,
        RETURN_ONE_TO_SOURCE,
        RETURN_ONE_TO_INPUT,
        PLACE_FROM_CURSOR,
        TAKE_SINGLE
    }

    public WithdrawalTask(StorageWithdrawalRequest selection, StoragePort port, Map<String, String> opening) {
        this.selection = selection;
        this.port = port;
        Map<String, String> parameters = new LinkedHashMap<>(opening);
        if (network()) StorageParameters.item(parameters, selection.itemKey(), selection.quantity());
        this.opening = Collections.unmodifiableMap(parameters);
        this.target = selection.targetRef();
        this.remaining = selection.quantity();
        this.stamp = selection.stamp();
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
        return "取出 " + selection.quantity()
            + " 个 "
            + selection.itemKey()
                .registryName();
    }

    @Override
    public Set<ResourceKey> declaredResources() {
        return Collections.singleton(target.resourceKey());
    }

    public boolean expects(ActionRequest request) {
        return pending != null && pending.equals(request);
    }

    public boolean inSession(SessionId session) {
        return target.sessionId()
            .equals(session);
    }

    public long delivered() {
        return selection.quantity() - remaining;
    }

    private boolean network() {
        return port.kind() == StoragePort.Kind.TERMINAL || port.kind() == StoragePort.Kind.HANDHELD;
    }

    @Override
    public List<GateCheck> gateChecks() {
        return Collections.singletonList(new SourceCheck(pending, stamp));
    }

    @Override
    public Optional<ActionRequest> nextAction(TaskExecutionView view) {
        if (!view.sessionId()
            .equals(target.sessionId())) throw new IllegalStateException("取物会话已变化");
        if (waitUntil != 0) {
            ContainerInventorySnapshot current = view.perception()
                .latestInventory(target, TelemetrySource.CONTAINER_SYNC)
                .orElseThrow(() -> new IllegalStateException("已失去输出窗口"));
            if (current.stamp()
                .version() <= stamp.version()) return Optional.empty();
            return nextStack(view, sync(view));
        }
        if (pending == null || (pending.actionKind() == ActionKind.MOVE_TO_TARGET && !pending.generation()
            .equals(view.generation()))) {
            if (port.kind() == StoragePort.Kind.HANDHELD) {
                return issue(view, ActionKind.OPEN_CONTAINER, AccessCapability.OPEN, opening);
            }
            return issue(view, ActionKind.MOVE_TO_TARGET, AccessCapability.VIEW, StorageParameters.move(port));
        }
        ActionOutcome outcome = view.lastOutcome()
            .orElseThrow(() -> new IllegalStateException("缺少取物回执"));
        if (!outcome.actionId()
            .equals(pending.actionId())) throw new IllegalStateException("取物回执不匹配");
        if (outcome.state() == ActionOutcomeState.NOT_SENT || outcome.state() == ActionOutcomeState.REJECTED) {
            return Optional.empty();
        }
        if (outcome.state() != ActionOutcomeState.CONFIRMED) throw new IllegalStateException("取物效果待核对");
        if (!pending.generation()
            .equals(view.generation()) && pending.actionKind() != ActionKind.CLOSE_CONTAINER) {
            throw new IllegalStateException("原窗口授权已撤销，请核对现场后重新选择");
        }
        switch (pending.actionKind()) {
            case MOVE_TO_TARGET:
                return issue(view, ActionKind.OPEN_CONTAINER, AccessCapability.OPEN, opening);
            case OPEN_CONTAINER:
                window = outcome.containerSessionId()
                    .filter(
                        w -> w.taskId()
                            .equals(id)
                            && w.targetRef()
                                .equals(target))
                    .orElseThrow(() -> new IllegalStateException("开窗目标不匹配"));
                return nextStack(view, sync(view));
            case ATOMIC_TRANSFER:
            case CONTAINER_CLICK:
                if (!outcome.containerSessionId()
                    .filter(window::equals)
                    .isPresent() || outcome.verifiedUnits() != expected) {
                    throw new IllegalStateException("窗口或数量变化，请核对已取物品");
                }
                ContainerInventorySnapshot updated = sync(view);
                if (click == Click.TAKE_SINGLE) {
                    held++;
                    int limit = view.perception()
                        .cursorStackLimit(window, selection.itemKey());
                    if (limit <= 0 || held > limit || held > remaining) throw new IllegalStateException("终端临时持物与需求不符");
                    if (held == limit || held == remaining) return click(view, Click.PLACE_FROM_CURSOR, held);
                    return takeOne(view);
                }
                if (click == Click.PICKUP_HALF || click == Click.PICKUP_TO_CURSOR) held = expected;
                if (click == Click.RETURN_ONE_TO_SOURCE || click == Click.RETURN_ONE_TO_INPUT) held--;
                if (click == Click.SHIFT_TRANSFER || click == Click.PLACE_FROM_CURSOR) {
                    remaining -= expected;
                    held = 0;
                    if (remaining == 0) {
                        return issue(view, ActionKind.CLOSE_CONTAINER, AccessCapability.OPEN, Collections.emptyMap());
                    }
                    return nextStack(view, updated);
                }
                if (held < portion) throw new IllegalStateException("临时持物不足");
                if (held == portion) return click(view, Click.PLACE_FROM_CURSOR, portion);
                return click(
                    view,
                    port.kind() == StoragePort.Kind.OUTPUT ? Click.RETURN_ONE_TO_INPUT : Click.RETURN_ONE_TO_SOURCE,
                    1);
            case CLOSE_CONTAINER:
                if (remaining != 0 || held != 0) throw new IllegalStateException("取物数量尚未核实");
                return Optional.empty();
            default:
                throw new IllegalStateException("不支持的取物步骤");
        }
    }

    @Override
    public OptionalLong passiveWaitDeadlineNanos() {
        return waitUntil == 0 ? OptionalLong.empty() : OptionalLong.of(waitUntil);
    }

    private ContainerInventorySnapshot sync(TaskExecutionView view) {
        ContainerInventorySnapshot current = view.perception()
            .latestInventory(target, TelemetrySource.CONTAINER_SYNC)
            .filter(
                s -> s.targetRef()
                    .equals(target) && s.slotOrderTrusted()
                    && s.stamp()
                        .version() > stamp.version()
                    && s.stamp()
                        .capturedAtMonotonicNanos() >= sentAt
                    && s.stamp()
                        .capturedAtMonotonicNanos() <= view.nowMonotonicNanos()
                    && s.stamp()
                        .freshnessMs(view.nowMonotonicNanos()) <= SYNC_AGE_MS)
            .orElseThrow(() -> new IllegalStateException("缺少本轮操作后的完整库存同步"));
        stamp = current.stamp();
        return current;
    }

    private Optional<ActionRequest> nextStack(TaskExecutionView view, ContainerInventorySnapshot current) {
        destination = view.perception()
            .emptyBackpackSlot(window)
            .orElseThrow(() -> new IllegalStateException("没有可核实的空背包格"));
        if (network()) return takeOne(view);
        SlotSnapshot chosen;
        if (port.kind() == StoragePort.Kind.OUTPUT) {
            VerifiedWindow physical = view.verifiedWindow()
                .filter(
                    w -> w.window()
                        .equals(window))
                .orElseThrow(() -> new IllegalStateException("缺少数字箱实体槽位映射"));
            Integer output = physical.slotNumbers()
                .get(1);
            input = physical.slotNumbers()
                .getOrDefault(0, -1);
            if (output == null || input < 0 || output == input) throw new IllegalStateException("缺少数字箱输入或输出槽");
            chosen = current.itemSlots()
                .stream()
                .filter(row -> row.slotIndex() == output)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("输出槽缺失"));
            if (chosen.count() == 0) {
                if (waitUntil == 0) waitUntil = view.nowMonotonicNanos() + 3_000_000_000L;
                return Optional.empty();
            }
            waitUntil = 0;
            if (!chosen.itemKey()
                .filter(selection.itemKey()::equals)
                .isPresent() || chosen.count() > 64
                || !current.itemSlots()
                    .contains(SlotSnapshot.empty(input))) {
                throw new IllegalStateException("输出已改变或输入槽被占用");
            }
        } else chosen = StackSelection.choose(current.itemSlots(), selection.itemKey(), remaining);
        source = chosen.slotIndex();
        portion = Math.min(remaining, chosen.count());
        if (chosen.count() == portion) return click(
            view,
            port.kind() == StoragePort.Kind.OUTPUT ? Click.PICKUP_TO_CURSOR : Click.SHIFT_TRANSFER,
            portion);
        long half = (chosen.count() + 1) / 2;
        return portion <= half ? click(view, Click.PICKUP_HALF, half)
            : click(view, Click.PICKUP_TO_CURSOR, chosen.count());
    }

    private Optional<ActionRequest> takeOne(TaskExecutionView view) {
        click = Click.TAKE_SINGLE;
        expected = 1;
        Map<String, String> params = new LinkedHashMap<>();
        params.put("adapterId", "ae2_terminal");
        params.put("protocolType", "CUSTOM_PACKET_ADAPTER");
        params.put("operationDirection", click.name());
        StorageParameters.item(params, selection.itemKey(), 1);
        return issue(view, ActionKind.ATOMIC_TRANSFER, AccessCapability.EXTRACT, params);
    }

    private Optional<ActionRequest> click(TaskExecutionView view, Click operation, long units) {
        click = operation;
        expected = units;
        ItemKey key = selection.itemKey();
        Map<String, String> params = new LinkedHashMap<>();
        params.put("operationDirection", operation.name());
        params.put("clickMode", operation == Click.SHIFT_TRANSFER ? "1" : "0");
        boolean returning = operation == Click.RETURN_ONE_TO_SOURCE || operation == Click.RETURN_ONE_TO_INPUT;
        params.put("clickButton", operation == Click.PICKUP_HALF || returning ? "1" : "0");
        if (operation == Click.PLACE_FROM_CURSOR) params.put("targetSlot", Integer.toString(destination));
        else params.put("sourceSlot", Integer.toString(operation == Click.RETURN_ONE_TO_INPUT ? input : source));
        StorageParameters.item(params, key, units);
        return issue(
            view,
            ActionKind.CONTAINER_CLICK,
            returning ? AccessCapability.INSERT : AccessCapability.EXTRACT,
            params);
    }

    private Optional<ActionRequest> issue(TaskExecutionView view, ActionKind kind, AccessCapability access,
        Map<String, String> parameters) {
        String step = (++sequence) + "-" + kind.name();
        sentAt = view.nowMonotonicNanos();
        EvidenceRequirement requirement = kind == ActionKind.CLOSE_CONTAINER ? EvidenceRequirement.NONE
            : new EvidenceRequirement(
                Collections.emptySet(),
                window == null ? DISPLAY_AGE_MS : SYNC_AGE_MS,
                stamp.telemetrySource(),
                false);
        pending = new ActionRequest(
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
            requirement,
            declaredResources(),
            parameters,
            0);
        return Optional.of(pending);
    }

    private final class SourceCheck implements GateCheck {

        private final ActionRequest action;
        private final SnapshotStamp evidence;
        private final boolean needsReturn;

        SourceCheck(ActionRequest action, SnapshotStamp evidence) {
            this.action = action;
            this.evidence = evidence;
            needsReturn = (click == Click.PICKUP_HALF || click == Click.PICKUP_TO_CURSOR) && expected > portion;
        }

        @Override
        public String pluginId() {
            return PLUGIN;
        }

        @Override
        public String ruleId() {
            return "selected_source";
        }

        @Override
        public GateDecision evaluate(GateCheckContext context) {
            WorldPerception perception = context.perception();
            boolean valid = action != null && action.equals(context.request());
            if (valid && action.actionKind() != ActionKind.CLOSE_CONTAINER) {
                Optional<ContainerInventorySnapshot> current = perception.latestInventory(
                    target,
                    action.containerSessionId()
                        .isPresent() ? TelemetrySource.CONTAINER_SYNC : TelemetrySource.HOLO_CACHE);
                valid = current.filter(
                    s -> s.targetRef()
                        .equals(target)
                        && s.stamp()
                            .equals(evidence))
                    .isPresent()
                    && perception.storagePort(target)
                        .filter(port::equals)
                        .isPresent()
                    && perception.evaluateSpatialAccess(target, AccessCapability.VIEW)
                        .allowed()
                    && perception.evaluateSpatialAccess(target, AccessCapability.OPEN)
                        .allowed()
                    && perception.evaluateSpatialAccess(target, AccessCapability.EXTRACT)
                        .allowed();
                if (valid && !action.containerSessionId()
                    .isPresent()) {
                    valid = selection.matchesSelection(current.get(), context.nowMonotonicNanos(), DISPLAY_AGE_MS);
                }
                if (valid && needsReturn) {
                    valid = perception.evaluateSpatialAccess(target, AccessCapability.INSERT)
                        .allowed();
                }
            }
            if (valid) return GateDecision.allow(GateId.G05, Collections.emptyList());
            return GateDecision.reject(
                GateId.G05,
                Collections.emptyList(),
                new GateReason(GateId.G05, "storage.source_changed", "取物来源、数量或权限已变化", Collections.emptyMap()));
        }
    }
}
