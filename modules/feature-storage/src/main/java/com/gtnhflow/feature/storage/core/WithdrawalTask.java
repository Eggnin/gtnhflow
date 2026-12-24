package com.gtnhflow.feature.storage.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.FlowTask;
import com.gtnhflow.api.publicapi.task.TaskExecutionView;

/** One selected source, one outstanding request. Only a verified backpack increase reduces the amount due. */
public final class WithdrawalTask implements FlowTask {

    public static final String PLUGIN = "storage";
    public static final long DISPLAY_AGE_MS = 120_000;
    private static final long SYNC_AGE_MS = 5_000;
    private final TaskId id = new TaskId("take-" + UUID.randomUUID());
    private final StorageWithdrawalRequest selection;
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

    private enum Click {
        SHIFT_TRANSFER, PICKUP_HALF, PICKUP_TO_CURSOR, RETURN_ONE_TO_SOURCE, PLACE_FROM_CURSOR
    }

    public WithdrawalTask(StorageWithdrawalRequest selection, Map<String, String> opening) {
        this.selection = selection;
        this.opening = Collections.unmodifiableMap(new LinkedHashMap<>(opening));
        this.target = selection.targetRef();
        this.remaining = selection.quantity();
        this.stamp = selection.stamp();
    }

    @Override public TaskId taskId() { return id; }
    @Override public String pluginId() { return PLUGIN; }
    @Override public String title() { return "取出 " + selection.quantity() + " 个 " + selection.itemKey().registryName(); }
    @Override public Set<ResourceKey> declaredResources() { return Collections.singleton(target.resourceKey()); }

    public boolean expects(ActionRequest request) {
        return pending != null && pending.equals(request);
    }

    public boolean inSession(SessionId session) {
        return target.sessionId().equals(session);
    }

    public long delivered() {
        return selection.quantity() - remaining;
    }

    @Override
    public List<GateCheck> gateChecks() {
        return Collections.singletonList(new SourceCheck(pending, stamp));
    }

    @Override
    public Optional<ActionRequest> nextAction(TaskExecutionView view) {
        if (!view.sessionId().equals(target.sessionId())) throw new IllegalStateException("取物会话已变化");
        if (pending == null || (pending.actionKind() == ActionKind.MOVE_TO_TARGET
            && !pending.generation().equals(view.generation()))) {
            return issue(view, ActionKind.MOVE_TO_TARGET, AccessCapability.VIEW,
                Collections.singletonMap("requireOpenLid", "true"));
        }
        ActionOutcome outcome = view.lastOutcome().orElseThrow(() -> new IllegalStateException("缺少取物回执"));
        if (!outcome.actionId().equals(pending.actionId())) throw new IllegalStateException("取物回执不匹配");
        if (outcome.state() == ActionOutcomeState.NOT_SENT || outcome.state() == ActionOutcomeState.REJECTED) {
            return Optional.empty();
        }
        if (outcome.state() != ActionOutcomeState.CONFIRMED) throw new IllegalStateException("取物效果待核对");
        if (!pending.generation().equals(view.generation()) && pending.actionKind() != ActionKind.CLOSE_CONTAINER) {
            throw new IllegalStateException("原窗口授权已撤销，请核对现场后重新选择");
        }
        switch (pending.actionKind()) {
            case MOVE_TO_TARGET:
                return issue(view, ActionKind.OPEN_CONTAINER, AccessCapability.OPEN, opening);
            case OPEN_CONTAINER:
                window = outcome.containerSessionId().filter(w -> w.taskId().equals(id) && w.targetRef().equals(target))
                    .orElseThrow(() -> new IllegalStateException("开窗目标不匹配"));
                return nextStack(view, sync(view));
            case CONTAINER_CLICK:
                if (!outcome.containerSessionId().filter(window::equals).isPresent() || outcome.verifiedUnits() != expected) {
                    throw new IllegalStateException("窗口或数量变化，请核对已取物品");
                }
                ContainerInventorySnapshot updated = sync(view);
                if (click == Click.PICKUP_HALF || click == Click.PICKUP_TO_CURSOR) held = expected;
                if (click == Click.RETURN_ONE_TO_SOURCE) held--;
                if (click == Click.SHIFT_TRANSFER || click == Click.PLACE_FROM_CURSOR) {
                    remaining -= expected;
                    held = 0;
                    if (remaining == 0) {
                        return issue(view, ActionKind.CLOSE_CONTAINER, AccessCapability.OPEN, Collections.emptyMap());
                    }
                    return nextStack(view, updated);
                }
                if (held < portion) throw new IllegalStateException("临时持物不足");
                return held > portion ? click(view, Click.RETURN_ONE_TO_SOURCE, 1)
                    : click(view, Click.PLACE_FROM_CURSOR, portion);
            case CLOSE_CONTAINER:
                if (remaining != 0 || held != 0) throw new IllegalStateException("取物数量尚未核实");
                return Optional.empty();
            default:
                throw new IllegalStateException("不支持的取物步骤");
        }
    }

    private ContainerInventorySnapshot sync(TaskExecutionView view) {
        ContainerInventorySnapshot current = view.perception().latestInventory(target, TelemetrySource.CONTAINER_SYNC)
            .filter(s -> s.targetRef().equals(target) && s.slotOrderTrusted() && s.stamp().version() > stamp.version()
                && s.stamp().capturedAtMonotonicNanos() >= sentAt
                && s.stamp().capturedAtMonotonicNanos() <= view.nowMonotonicNanos()
                && s.stamp().freshnessMs(view.nowMonotonicNanos()) <= SYNC_AGE_MS)
            .orElseThrow(() -> new IllegalStateException("缺少本轮操作后的完整库存同步"));
        stamp = current.stamp();
        return current;
    }

    private Optional<ActionRequest> nextStack(TaskExecutionView view, ContainerInventorySnapshot current) {
        SlotSnapshot chosen = StackSelection.choose(current.itemSlots(), selection.itemKey(), remaining);
        source = chosen.slotIndex();
        portion = Math.min(remaining, chosen.count());
        destination = view.perception().emptyBackpackSlot(window)
            .orElseThrow(() -> new IllegalStateException("没有可核实的空背包格"));
        if (chosen.count() == portion) return click(view, Click.SHIFT_TRANSFER, portion);
        long half = (chosen.count() + 1) / 2;
        return portion <= half ? click(view, Click.PICKUP_HALF, half) : click(view, Click.PICKUP_TO_CURSOR, chosen.count());
    }

    private Optional<ActionRequest> click(TaskExecutionView view, Click operation, long units) {
        click = operation;
        expected = units;
        ItemKey key = selection.itemKey();
        Map<String, String> params = new LinkedHashMap<>();
        params.put("operationDirection", operation.name());
        params.put("clickMode", operation == Click.SHIFT_TRANSFER ? "1" : "0");
        params.put("clickButton", operation == Click.PICKUP_HALF || operation == Click.RETURN_ONE_TO_SOURCE ? "1" : "0");
        if (operation == Click.PLACE_FROM_CURSOR) params.put("targetSlot", Integer.toString(destination));
        else params.put("sourceSlot", Integer.toString(source));
        params.put("expectedItemRegistry", key.registryName());
        params.put("expectedItemMeta", Integer.toString(key.meta()));
        key.equivalenceNbt().ifPresent(tag -> {
            params.put("expectedItemNbtHash", tag.canonicalHash());
            params.put("expectedItemNbtPayload", tag.canonicalPayload());
        });
        params.put("expectedDeltaUnits", Long.toString(units));
        return issue(view, ActionKind.CONTAINER_CLICK, operation == Click.RETURN_ONE_TO_SOURCE
            ? AccessCapability.INSERT : AccessCapability.EXTRACT, params);
    }

    private Optional<ActionRequest> issue(TaskExecutionView view, ActionKind kind, AccessCapability access,
        Map<String, String> parameters) {
        String step = (++sequence) + "-" + kind.name();
        sentAt = view.nowMonotonicNanos();
        EvidenceRequirement requirement = kind == ActionKind.CLOSE_CONTAINER ? EvidenceRequirement.NONE
            : new EvidenceRequirement(Collections.emptySet(), window == null ? DISPLAY_AGE_MS : SYNC_AGE_MS,
                stamp.telemetrySource(), false);
        pending = new ActionRequest(new ActionId(id.value() + "-" + step), id, view.generation(),
            new StepId(step), PLUGIN, kind, kind.requiredExecutionMode(), target, access, window,
            requirement, declaredResources(), parameters, 0);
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

        @Override public String pluginId() { return PLUGIN; }
        @Override public String ruleId() { return "selected_source"; }

        @Override
        public GateDecision evaluate(GateCheckContext context) {
            WorldPerception perception = context.perception();
            boolean valid = action != null && action.equals(context.request());
            if (valid && action.actionKind() != ActionKind.CLOSE_CONTAINER) {
                Optional<ContainerInventorySnapshot> current = perception.latestInventory(target, TelemetrySource.HOLO_CACHE);
                valid = current.filter(s -> s.targetRef().equals(target) && s.stamp().equals(evidence)).isPresent()
                    && perception.evaluateSpatialAccess(target, AccessCapability.VIEW).allowed()
                    && perception.evaluateSpatialAccess(target, AccessCapability.OPEN).allowed()
                    && perception.evaluateSpatialAccess(target, AccessCapability.EXTRACT).allowed();
                if (valid && !action.containerSessionId().isPresent()) {
                    valid = selection.matchesSelection(current.get(), context.nowMonotonicNanos(), DISPLAY_AGE_MS);
                }
                if (valid && needsReturn) {
                    valid = perception.evaluateSpatialAccess(target, AccessCapability.INSERT).allowed();
                }
            }
            if (valid) return GateDecision.allow(GateId.G05, Collections.emptyList());
            return GateDecision.reject(GateId.G05, Collections.emptyList(), new GateReason(GateId.G05,
                "storage.source_changed", "取物来源、数量或权限已变化", Collections.emptyMap()));
        }
    }
}
