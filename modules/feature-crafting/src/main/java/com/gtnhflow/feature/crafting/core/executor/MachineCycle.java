package com.gtnhflow.feature.crafting.core.executor;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Role;
import com.gtnhflow.feature.crafting.core.multiblock.MachineStation;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan;
import com.gtnhflow.feature.crafting.core.planner.Recipe;

/**
 * Receipt accounting for one deterministic solid batch. Does not open a window, generate
 * permissions or send an action. Only a protocol with verified machine-side transfers may drive it.
 */
public final class MachineCycle {

    public enum Phase { LOADING, WAITING_FOR_START, RUNNING, COLLECTING, COMPLETE, STOPPED, UNKNOWN }

    private final MachineStation station;
    private final TaskId task;
    private TaskGeneration generation;
    private final long deadline;
    private final TargetRef output;
    private final int outputSlot;
    private final ItemKey product;
    private final long yield;
    private final Map<ItemKey, Long> remaining = new LinkedHashMap<>();
    private final Set<ActionId> settled = new HashSet<>();
    private Phase phase = Phase.LOADING;
    private SnapshotStamp lastController;
    private long lastChange;
    private long startedAt;
    private long lastInsertSent;
    private String progressText = "";
    private ActionRequest pending;
    private ItemKey moving;
    private long units;
    private long received;

    public MachineCycle(CraftPlan.Stage stage, TaskId task, TaskGeneration generation, TargetRef output,
        int outputSlot, WorldPerception world, long now, long deadline) {
        this(stage, task, generation, output, outputSlot, world, now, deadline, null);
    }

    MachineCycle(CraftPlan.Stage stage, TaskId task, TaskGeneration generation, TargetRef output,
        int outputSlot, WorldPerception world, long now, long deadline, ContainerInventorySnapshot baseline) {
        station = stage.station.orElseThrow(() -> new IllegalArgumentException("工序缺少机器绑定"));
        Recipe recipe = stage.recipe;
        if (!station.accepts(recipe) || !recipe.guaranteed || recipe.recovery || recipe.output.isFluid()
            || deadline <= now || outputSlot < 0 || !matches(output, Role.ITEM_OUT)) {
            throw new IllegalArgumentException("不支持此工序或输出位置 " + output.position());
        }
        for (Recipe.Input input : recipe.inputs) {
            if (input.tool || input.material.isFluid()) throw new IllegalArgumentException("此路径仅核对单批消耗型固体");
            remaining.merge(input.material.item().get(), input.quantity, Math::addExact);
        }
        this.task = task;
        this.generation = generation;
        this.output = output;
        this.outputSlot = outputSlot;
        this.deadline = deadline;
        product = recipe.output.item().get();
        yield = recipe.yield;
        lastController = station.verify(world, now, true).stamp();
        lastChange = baseline == null ? now : baseline.stamp().capturedAtMonotonicNanos();
        if (slot(world, output, outputSlot, now, baseline == null ? lastController.capturedAtMonotonicNanos() : lastChange,
            baseline).presence() != SlotPresence.EMPTY) {
            throw stop("输出槽已有物品，请先人工核对");
        }
    }

    public Phase phase() { return phase; }
    String progressText() { return progressText; }
    void resume(TaskGeneration next) {
        if (pending != null || next.compareTo(generation) <= 0 || phase == Phase.UNKNOWN || phase == Phase.STOPPED) {
            throw stop("不能恢复尚未核对的操作");
        }
        generation = next;
    }
    public long received() { return received; }
    public boolean awaitingReceipt() { return pending != null; }
    public Map<ItemKey, Long> remaining() { return Collections.unmodifiableMap(new LinkedHashMap<>(remaining)); }

    private boolean matches(TargetRef target, Role role) {
        if (station.binding.machine.role == Role.SINGLE) return target.equals(station.controller);
        return target.equals(station.targets.get(target.position())) && station.binding.ports.containsKey(target.position())
            && station.binding.ports.get(target.position()).role == role;
    }

    /** Register a single exact, window-bound intent before submission. Sending remains the kernel's job. */
    public void expect(ActionRequest request, ItemKey item, long count, int machineSlot, WorldPerception world, long now) {
        expect(request, item, count, machineSlot, world, now, null);
    }

    void expect(ActionRequest request, ItemKey item, long count, int machineSlot, WorldPerception world, long now,
        ContainerInventorySnapshot baseline) {
        if (pending != null || (phase != Phase.LOADING && phase != Phase.COLLECTING)) {
            throw new IllegalStateException("当前阶段不能发起物品转移 " + phase);
        }
        boolean load = phase == Phase.LOADING;
        TargetRef target = request.targetRef();
        ContainerSessionId window = request.containerSessionId().orElseThrow(() -> stop("缺少窗口身份"));
        Map<String, String> params = request.parameters();
        boolean click = request.actionKind() == ActionKind.CONTAINER_CLICK;
        if (now < lastChange || now >= deadline || settled.contains(request.actionId())
            || !task.equals(request.taskId()) || !generation.equals(request.generation())
            || !task.equals(window.taskId()) || !target.equals(window.targetRef())
            || (!click && request.actionKind() != ActionKind.ATOMIC_TRANSFER) || !"feature-crafting".equals(request.pluginId())
            || request.requiredCapability() != (load ? AccessCapability.INSERT : AccessCapability.EXTRACT)
            || (load && target.equals(output) && machineSlot == outputSlot)
            || !(load ? matches(target, Role.ITEM_IN) : target.equals(output) && machineSlot == outputSlot)
            || count <= 0 || count > (load ? remaining.getOrDefault(item, 0L) : yield - received)
            || (!load && !product.equals(item)) || !matchesParameters(params, item, count, load, machineSlot, click)) {
            throw stop("转移意图与机器、仓室、物品或剩余数量不符");
        }
        lastController = check(world, now, true).stamp();
        SlotSnapshot current = slot(world, target, machineSlot, now, load ? lastChange : outputNotBefore(), baseline);
        if (load ? current.presence() != SlotPresence.EMPTY
            : !current.itemKey().equals(Optional.of(product)) || current.count() != yield - received) {
            throw stop("槽位已有原料或产物归属不明确");
        }
        pending = request;
        if (load) lastInsertSent = now;
        moving = item;
        units = count;
        lastChange = now;
    }

    private static boolean matchesParameters(Map<String, String> params, ItemKey item, long count,
        boolean load, int slot, boolean click) {
        String direction = click ? (load ? "PLACE_IN_SLOT" : "PICKUP_TO_CURSOR")
            : (load ? "DIRECT_INSERT" : "DIRECT_EXTRACT");
        return slot >= 0 && Integer.toString(slot).equals(params.get(load ? "targetSlot" : "sourceSlot"))
            && direction.equals(params.get("operationDirection"))
            && Long.toString(count).equals(params.get("expectedDeltaUnits"))
            && item.registryName().equals(params.get("expectedItemRegistry"))
            && Integer.toString(item.meta()).equals(params.get("expectedItemMeta"))
            && item.equivalenceNbt().map(n -> n.canonicalHash()).equals(Optional.ofNullable(params.get("expectedItemNbtHash")))
            && item.equivalenceNbt().map(n -> n.canonicalPayload()).equals(Optional.ofNullable(params.get("expectedItemNbtPayload")));
    }

    public void settle(ActionOutcome outcome) {
        if (settled.contains(outcome.actionId()) || phase == Phase.UNKNOWN || phase == Phase.STOPPED
            || phase == Phase.COMPLETE) return;
        if (pending == null || !pending.actionId().equals(outcome.actionId())) throw stop("未匹配到本次转移回执");
        if (outcome.state() == ActionOutcomeState.PENDING) {
            if (outcome.verifiedUnits() != 0) throw stop("等待中的转移不能提前入账");
            return;
        }
        settled.add(outcome.actionId());
        ActionRequest request = pending;
        pending = null;
        if (outcome.state() == ActionOutcomeState.UNKNOWN) {
            phase = Phase.UNKNOWN;
            return;
        }
        if (outcome.state() != ActionOutcomeState.CONFIRMED) {
            phase = outcome.verifiedUnits() == 0 ? Phase.STOPPED : Phase.UNKNOWN;
            return;
        }
        if (!outcome.containerSessionId().equals(request.containerSessionId())
            || !outcome.affectedResources().contains(request.targetRef().resourceKey())
            || outcome.recordedAtMonotonicNanos() < lastChange || outcome.recordedAtMonotonicNanos() >= deadline
            || outcome.verifiedUnits() != units) {
            phase = Phase.UNKNOWN;
            return;
        }
        lastChange = outcome.recordedAtMonotonicNanos();
        if (phase == Phase.LOADING) {
            long left = remaining.get(moving) - units;
            if (left > 0) remaining.put(moving, left);
            else remaining.remove(moving);
            if (remaining.isEmpty()) phase = Phase.WAITING_FOR_START;
        } else {
            received += units;
            if (received == yield) phase = Phase.COMPLETE;
        }
    }

    /** Only a newer observed running -> idle transition permits checking the output. Time never creates stock. */
    public void observe(WorldPerception world, long now) {
        if (phase == Phase.STOPPED || phase == Phase.UNKNOWN || phase == Phase.COMPLETE) return;
        if (now < lastChange || now >= deadline) throw stop("机器等待超时或时钟倒退，请人工核对");
        if (pending != null) return;
        TargetTelemetrySnapshot live = check(world, now, phase == Phase.LOADING || phase == Phase.COLLECTING);
        SnapshotStamp stamp = live.stamp();
        // An active WAILA packet can arrive between sending the last placement and its S32.
        // Never act on it before settlement or use a sample from before this placement.
        long since = phase == Phase.WAITING_FOR_START ? lastInsertSent : lastChange;
        if (stamp.version() <= lastController.version() || stamp.capturedAtMonotonicNanos() <= since) return;
        lastController = stamp;
        if (live.active().value().get() && live.progressTicks().isKnown() && live.maxProgressTicks().isKnown()) {
            progressText = " " + live.progressTicks().value().get() + " / " + live.maxProgressTicks().value().get() + " tick";
        } else {
            progressText = "";
        }
        if (phase == Phase.WAITING_FOR_START && live.active().value().get()) {
            phase = Phase.RUNNING;
            startedAt = stamp.capturedAtMonotonicNanos();
            lastChange = stamp.capturedAtMonotonicNanos();
        } else if (phase == Phase.RUNNING && !live.active().value().get()) {
            phase = Phase.COLLECTING;
            lastChange = stamp.capturedAtMonotonicNanos();
        }
    }

    private TargetTelemetrySnapshot check(WorldPerception world, long now, boolean idle) {
        try {
            TargetTelemetrySnapshot live = station.verify(world, now, idle);
            if (live.stamp().version() < lastController.version()
                || live.stamp().capturedAtMonotonicNanos() < lastController.capturedAtMonotonicNanos()) {
                throw stop("机器遥测版本倒退");
            }
            return live;
        } catch (IllegalStateException invalid) {
            phase = Phase.STOPPED;
            throw invalid;
        }
    }

    // Inventory updates may arrive before the next idle report. Require the actual start and
    // a fresh, matching output, without demanding that the server repeat an unchanged slot.
    long outputNotBefore() { return received == 0 ? startedAt : lastChange; }

    private SlotSnapshot slot(WorldPerception world, TargetRef target, int index, long now, long since,
        ContainerInventorySnapshot baseline) {
        ContainerInventorySnapshot sync = baseline != null ? baseline
            : world.latestInventory(target, TelemetrySource.CONTAINER_SYNC)
                .orElseThrow(() -> stop("没有可信的机器槽位同步"));
        SnapshotStamp stamp = sync.stamp();
        if (!sync.slotOrderTrusted() || !target.equals(sync.targetRef())
            || stamp.telemetrySource() != TelemetrySource.CONTAINER_SYNC || !target.sessionId().equals(stamp.sessionId())
            || !target.dimensionId().equals(stamp.dimensionId()) || stamp.capturedAtMonotonicNanos() < since
            || stamp.capturedAtMonotonicNanos() > now || stamp.freshnessMs(now) > station.maxAgeMs()) {
            throw stop("机器槽位证据失效");
        }
        SlotSnapshot result = null;
        Set<Integer> seen = new HashSet<>();
        for (SlotSnapshot slot : sync.itemSlots()) {
            if (!slot.isKnown() || !seen.add(slot.slotIndex())) throw stop("机器槽位未知或重复");
            if (slot.slotIndex() == index) result = slot;
        }
        if (result == null) throw stop("机器槽位不存在");
        return result;
    }

    private IllegalStateException stop(String reason) {
        phase = pending == null ? Phase.STOPPED : Phase.UNKNOWN;
        return new IllegalStateException(reason + " " + station.controller.position());
    }
}
