package com.gtnhflow.platform.runtime.withdrawal;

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
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.FluidWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.perception.VerifiedWindow;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.TaskExecutionView;
import com.gtnhflow.api.publicapi.task.Withdrawal;
import com.gtnhflow.api.publicapi.task.WithdrawalService;

/**
 * GTNHRTS GtStorageTank's physical input and output, one authorized empty carrier per cycle.
 * A server-filled output must be accompanied by a matching tank loss before collection.
 */
final class TankWindowTask implements Withdrawal {

    private enum Phase {
        MOVE,
        OPEN,
        PICK_EMPTY,
        INSERT,
        RESTORE,
        WAIT,
        PICK_FULL,
        PLACE,
        FILL_HAND,
        CLOSE
    }

    private final TaskId id;
    private final String owner;
    private final String prefix = "take-" + UUID.randomUUID() + "-";
    private final FluidWithdrawalRequest request;
    private final CarrierFill fill;
    private final StoragePort port;
    private final boolean network;
    private final TargetRef target;
    private final Map<String, String> opening;
    private ContainerSessionId window;
    private ActionRequest pending;
    private Phase phase;
    private int step;
    private int input, output, destination, emptyCount;
    private long delivered, before, deadline, expected;

    TankWindowTask(String owner, TaskId id, FluidWithdrawalRequest request, CarrierFill fill, StoragePort port,
        Map<String, String> opening) {
        this.owner = owner;
        this.id = id;
        this.request = request;
        this.port = port;
        network = port.kind() == StoragePort.Kind.TERMINAL || port.kind() == StoragePort.Kind.HANDHELD;
        this.fill = fill;
        this.target = request.targetRef();
        this.opening = new LinkedHashMap<>(opening);
        StorageParameters.carrier(this.opening, fill);
    }

    @Override
    public TaskId taskId() {
        return id;
    }

    @Override
    public String pluginId() {
        return owner;
    }

    @Override
    public String title() {
        return "从储罐取出 " + request.amountMb() + " mB";
    }

    @Override
    public boolean inSession(SessionId session) {
        return target.sessionId()
            .equals(session);
    }

    @Override
    public boolean expects(ActionRequest action) {
        return action.equals(pending);
    }

    @Override
    public long delivered() {
        return delivered;
    }

    @Override
    public String unit() {
        return "mB";
    }

    @Override
    public Set<ResourceKey> declaredResources() {
        return Collections.singleton(target.resourceKey());
    }

    @Override
    public OptionalLong passiveWaitDeadlineNanos() {
        return phase == Phase.WAIT ? OptionalLong.of(deadline) : OptionalLong.empty();
    }

    @Override
    public List<GateCheck> gateChecks() {
        final ActionRequest expectedRequest = pending;
        return Collections.singletonList(new GateCheck() {

            @Override
            public String pluginId() {
                return owner;
            }

            @Override
            public String ruleId() {
                return "one_carrier";
            }

            @Override
            public GateDecision evaluate(GateCheckContext context) {
                WorldPerception world = context.perception();
                if (context.request()
                    .equals(expectedRequest)
                    && world.evaluateSpatialAccess(target, AccessCapability.VIEW)
                        .allowed()
                    && world.evaluateSpatialAccess(target, AccessCapability.EXTRACT)
                        .allowed()
                    && (network || world.evaluateSpatialAccess(target, AccessCapability.INSERT)
                        .allowed())
                    && world.storagePort(target)
                        .filter(port::equals)
                        .isPresent()
                    && world.evaluateSpatialAccess(target, AccessCapability.OPEN)
                        .allowed()) {
                    return GateDecision.allow(GateId.G05, Collections.emptyList());
                }
                return GateDecision.reject(
                    GateId.G05,
                    Collections.emptyList(),
                    new GateReason(GateId.G05, "storage.tank_changed", "储罐、容器或权限已经变化", Collections.emptyMap()));
            }
        });
    }

    @Override
    public Optional<ActionRequest> nextAction(TaskExecutionView view) {
        if (!inSession(view.sessionId())) throw new IllegalStateException("取液会话已变化");
        if (phase == null || phase == Phase.MOVE && !pending.generation()
            .equals(view.generation())) {
            if (port.kind() == StoragePort.Kind.HANDHELD)
                return issue(view, Phase.OPEN, ActionKind.OPEN_CONTAINER, AccessCapability.OPEN, opening);
            return issue(
                view,
                Phase.MOVE,
                ActionKind.MOVE_TO_TARGET,
                AccessCapability.VIEW,
                StorageParameters.move(port));
        }
        if (phase == Phase.WAIT) return awaitOutput(view);
        ActionOutcome result = view.lastOutcome()
            .filter(
                o -> o.actionId()
                    .equals(pending.actionId()))
            .orElseThrow(() -> new IllegalStateException("取液回执缺失"));
        if (result.state() == ActionOutcomeState.REJECTED || result.state() == ActionOutcomeState.NOT_SENT) {
            return Optional.empty();
        }
        if (result.state() != ActionOutcomeState.CONFIRMED || !pending.generation()
            .equals(view.generation())) {
            throw new IllegalStateException("取液回执或任务代次已失效");
        }
        if (phase == Phase.MOVE)
            return issue(view, Phase.OPEN, ActionKind.OPEN_CONTAINER, AccessCapability.OPEN, opening);
        if (phase == Phase.CLOSE) return Optional.empty();
        if (phase == Phase.OPEN) {
            window = result.containerSessionId()
                .filter(
                    w -> w.taskId()
                        .equals(id)
                        && w.targetRef()
                            .equals(target))
                .orElseThrow(() -> new IllegalStateException("未证实储罐窗口归属"));
            if (network) {
                destination = fill.slot();
                return click(view, Phase.PICK_EMPTY, "PICKUP_CARRIER", fill.slot(), fill.empty(), 1);
            }
            VerifiedWindow baseline = current(view);
            input = baseline.slotNumbers()
                .getOrDefault(0, -1);
            output = baseline.slotNumbers()
                .getOrDefault(1, -1);
            if (input < 0 || output < 0 || input == output) throw new IllegalStateException("储罐槽位映射不完整");
            return begin(view);
        }
        if (result.verifiedUnits() != expected || !result.containerSessionId()
            .filter(window::equals)
            .isPresent()) {
            throw new IllegalStateException("实际移动的容器数量或窗口不符");
        }
        switch (phase) {
            case PICK_EMPTY:
                if (network) {
                    Map<String, String> params = new LinkedHashMap<>();
                    params.put("adapterId", "ae2_terminal");
                    params.put("protocolType", "CUSTOM_PACKET_ADAPTER");
                    params.put("operationDirection", "FILL_CARRIER");
                    StorageParameters.carrier(params, fill);
                    expected = fill.amountMb();
                    return issue(view, Phase.FILL_HAND, ActionKind.ATOMIC_TRANSFER, AccessCapability.EXTRACT, params);
                }
                ContainerInventorySnapshot tank = current(view).inventory();
                if (before != amount(view) || !tank.itemSlots()
                    .contains(SlotSnapshot.empty(input))
                    || !tank.itemSlots()
                        .contains(SlotSnapshot.empty(output))) {
                    throw new IllegalStateException("储罐液位或输入输出槽已经变化");
                }
                return click(view, Phase.INSERT, "INSERT_CARRIER", input, fill.empty(), 1);
            case FILL_HAND:
                return click(view, Phase.PLACE, "PLACE_FROM_CURSOR", destination, fill.filled(), 1);
            case INSERT:
                if (emptyCount > 1)
                    return click(view, Phase.RESTORE, "PLACE_FROM_CURSOR", fill.slot(), fill.empty(), emptyCount - 1);
                return waitForOutput(view);
            case RESTORE:
                return waitForOutput(view);
            case PICK_FULL:
                return click(view, Phase.PLACE, "PLACE_FROM_CURSOR", destination, fill.filled(), 1);
            case PLACE:
                delivered += fill.amountMb();
                if (delivered == request.amountMb()) {
                    return issue(
                        view,
                        Phase.CLOSE,
                        ActionKind.CLOSE_CONTAINER,
                        AccessCapability.OPEN,
                        Collections.emptyMap());
                }
                return begin(view);
            default:
                throw new IllegalStateException("储罐步骤已失效");
        }
    }

    private Optional<ActionRequest> begin(TaskExecutionView view) {
        VerifiedWindow current = current(view);
        if (!current.inventory()
            .itemSlots()
            .contains(SlotSnapshot.empty(input))
            || !current.inventory()
                .itemSlots()
                .contains(SlotSnapshot.empty(output))
            || !current.cursor()
                .equals(SlotSnapshot.empty(0)))
            throw new IllegalStateException("储罐输入输出槽必须为空");
        emptyCount = fill.count() - (int) (delivered / fill.amountMb());
        if (!current.backpack()
            .get(fill.slot())
            .equals(SlotSnapshot.occupied(fill.slot(), fill.empty(), emptyCount))) {
            throw new IllegalStateException("已选空容器发生变化");
        }
        before = amount(view);
        if (before < request.amountMb() - delivered) throw new IllegalStateException("储罐余量不足");
        destination = view.perception()
            .emptyBackpackSlot(window)
            .orElseThrow(() -> new IllegalStateException("没有可放置满容器的空格"));
        return click(view, Phase.PICK_EMPTY, "PICKUP_CARRIER", fill.slot(), fill.empty(), emptyCount);
    }

    private Optional<ActionRequest> waitForOutput(TaskExecutionView view) {
        phase = Phase.WAIT;
        deadline = view.nowMonotonicNanos() + 5_000_000_000L;
        return awaitOutput(view);
    }

    private Optional<ActionRequest> awaitOutput(TaskExecutionView view) {
        VerifiedWindow current = current(view);
        long loss = before - amount(view);
        if (loss != 0 && loss != fill.amountMb()) throw new IllegalStateException("储罐实测扣量不同");
        if (loss == 0 || !current.inventory()
            .itemSlots()
            .contains(SlotSnapshot.empty(input))
            || current.inventory()
                .itemSlots()
                .contains(SlotSnapshot.empty(output)))
            return Optional.empty();
        if (!current.inventory()
            .itemSlots()
            .contains(SlotSnapshot.occupied(output, fill.filled(), 1))) {
            throw new IllegalStateException("输出槽与指定满容器不符");
        }
        return click(view, Phase.PICK_FULL, "PICKUP_TO_CURSOR", output, fill.filled(), 1);
    }

    private VerifiedWindow current(TaskExecutionView view) {
        return view.verifiedWindow()
            .filter(
                v -> v.window()
                    .equals(window)
                    && v.generation()
                        .equals(view.generation()))
            .orElseThrow(() -> new IllegalStateException("储罐窗口已失效"));
    }

    private long amount(TaskExecutionView view) {
        ContainerInventorySnapshot tank = view.perception()
            .latestInventory(target, TelemetrySource.CLIENT_WORLD)
            .orElseThrow(() -> new IllegalStateException("缺少储罐实测"));
        if (tank.fluidSlots()
            .size() != 1) throw new IllegalStateException("储罐流体槽不明确");
        FluidSlotSnapshot row = tank.fluidSlots()
            .get(0);
        if (row.presence() == SlotPresence.UNKNOWN || !row.fluidKey()
            .orElse(request.fluidKey())
            .equals(request.fluidKey())) {
            throw new IllegalStateException("储罐中的流体已变化");
        }
        return row.amountMb();
    }

    private Optional<ActionRequest> click(TaskExecutionView view, Phase next, String direction, int slot, ItemKey key,
        long count) {
        expected = count;
        Map<String, String> params = new LinkedHashMap<>();
        params.put("operationDirection", direction);
        params.put("clickMode", "0");
        params.put("clickButton", next == Phase.INSERT ? "1" : "0");
        params.put(next == Phase.PLACE || next == Phase.RESTORE ? "targetSlot" : "sourceSlot", Integer.toString(slot));
        StorageParameters.item(params, key, count);
        return issue(
            view,
            next,
            ActionKind.CONTAINER_CLICK,
            !network && (next == Phase.PICK_EMPTY || next == Phase.INSERT) ? AccessCapability.INSERT
                : AccessCapability.EXTRACT,
            params);
    }

    private Optional<ActionRequest> issue(TaskExecutionView view, Phase next, ActionKind kind,
        AccessCapability capability, Map<String, String> params) {
        if (window == null && !request.matches(
            view.perception()
                .latestInventory(target, TelemetrySource.CLIENT_WORLD)
                .orElse(null),
            view.nowMonotonicNanos(),
            WithdrawalService.DISPLAY_AGE_MS)) throw new IllegalStateException("储罐证据已变化");
        phase = next;
        String name = prefix + next + "-" + ++step;
        EvidenceRequirement evidence = next == Phase.CLOSE ? EvidenceRequirement.NONE
            : new EvidenceRequirement(
                Collections.emptySet(),
                window == null ? WithdrawalService.DISPLAY_AGE_MS : 5000,
                window == null ? TelemetrySource.CLIENT_WORLD : TelemetrySource.CONTAINER_SYNC,
                false);
        pending = new ActionRequest(
            new ActionId(id.value() + "-" + name),
            id,
            view.generation(),
            new StepId(name),
            pluginId(),
            kind,
            kind.requiredExecutionMode(),
            target,
            capability,
            window,
            evidence,
            declaredResources(),
            params,
            0);
        return Optional.of(pending);
    }
}
