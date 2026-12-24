package com.gtnhflow.feature.crafting.core.executor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.VerifiedWindow;
import com.gtnhflow.api.publicapi.task.FlowTask;
import com.gtnhflow.api.publicapi.task.TaskExecutionView;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Role;
import com.gtnhflow.feature.crafting.core.multiblock.MachineStation;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan;
import com.gtnhflow.feature.crafting.core.planner.Recipe;
import com.gtnhflow.feature.crafting.core.singleblock.SolidSlots;

/** Single-window, one-batch order. Every physical operation returns to the kernel as a separate intent. */
public final class SingleMachineTask implements FlowTask, GateCheck {

    private final TaskId id = new TaskId(UUID.randomUUID().toString());
    private final CraftPlan.Stage stage;
    private final MachineStation station;
    private final TargetRef target;
    private final SolidSlots layout;
    private final List<SlotSnapshot> sources;
    private final Set<ResourceKey> resources;
    private final Map<String, String> opening;
    private final long deadline;
    private long openedAt;
    private TaskGeneration generation;
    private ContainerSessionId window;
    private Map<Integer, Integer> mapping;
    private MachineCycle cycle;
    private ActionRequest pending;
    private int inserted;
    private boolean waiting;
    private boolean finished;

    public SingleMachineTask(CraftPlan.Stage stage, List<SlotSnapshot> approved, Map<String, String> opening, long deadline) {
        this.stage = stage;
        this.deadline = deadline;
        this.opening = Collections.unmodifiableMap(new LinkedHashMap<>(opening));
        station = stage.station.orElseThrow(() -> new IllegalArgumentException("请先绑定单机"));
        target = station.controller;
        layout = station.model.solidSlots.orElseThrow(() -> new IllegalArgumentException("没有可核对的物品槽布局"));
        Recipe recipe = stage.recipe;
        if (station.binding.machine.role != Role.SINGLE || !station.accepts(recipe) || stage.batches != 1
            || recipe.recovery || !recipe.guaranteed || recipe.output.isFluid() || recipe.yield > 64
            || recipe.inputs.size() > layout.inputs.size()) throw new IllegalArgumentException("仅支持单机单批确定性固体配方");
        List<SlotSnapshot> available = new ArrayList<>(approved);
        List<SlotSnapshot> ordered = new ArrayList<>();
        Set<Integer> used = new HashSet<>();
        for (Recipe.Input input : recipe.inputs) {
            if (input.tool || input.material.isFluid()) throw new IllegalArgumentException("本次不支持流体、模具或电路");
            SlotSnapshot stack = available.stream().filter(s -> s.slotIndex() < 36 && s.count() == input.quantity
                && s.count() <= 64 && s.itemKey().equals(input.material.item())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("缺少与配方用量相符的授权背包整堆"));
            if (!used.add(stack.slotIndex())) throw new IllegalArgumentException("背包来源重复");
            available.remove(stack);
            ordered.add(stack);
        }
        if (!available.isEmpty()) throw new IllegalArgumentException("授权清单包含额外物品");
        sources = Collections.unmodifiableList(ordered);
        Set<ResourceKey> keys = new LinkedHashSet<>();
        keys.add(target.resourceKey());
        DimensionId playerDomain = new DimensionId(0);
        keys.add(new ResourceKey("player", playerDomain, "cursor"));
        for (int i = 0; i < 36; i++) keys.add(new ResourceKey("player", playerDomain, "slot:" + i));
        resources = Collections.unmodifiableSet(keys);
    }

    public TaskId taskId() { return id; }
    public String pluginId() { return "feature-crafting"; }
    public String title() { return "单机加工 " + target.position(); }
    public String ruleId() { return "single_machine"; }
    public Set<ResourceKey> declaredResources() { return resources; }
    public List<GateCheck> gateChecks() { return Collections.singletonList(this); }

    public boolean owns(ActionRequest request) {
        return !finished && request.equals(pending);
    }

    @Override
    public OptionalLong passiveWaitDeadlineNanos() {
        return waiting ? OptionalLong.of(deadline) : OptionalLong.empty();
    }

    @Override
    public GateDecision evaluate(GateCheckContext context) {
        ActionRequest request = context.request();
        try {
            if (!owns(request)) throw new IllegalStateException("请求不属于当前工序");
            if (request.actionKind() != ActionKind.CLOSE_CONTAINER) {
                boolean observeRunning = request.actionKind() == ActionKind.OPEN_CONTAINER && cycle != null
                    && (cycle.phase() == MachineCycle.Phase.RUNNING || cycle.phase() == MachineCycle.Phase.WAITING_FOR_START);
                station.verify(context.perception(), context.nowMonotonicNanos(), !observeRunning);
            }
            return GateDecision.allow(GateId.G05, Collections.emptyList());
        } catch (IllegalStateException failure) {
            return GateDecision.reject(GateId.G05, Collections.emptyList(), new GateReason(GateId.G05,
                "MACHINE_CHANGED", failure.getMessage(), Collections.singletonMap("target", target.position().toString())));
        }
    }

    @Override
    public Optional<ActionRequest> nextAction(TaskExecutionView view) {
        waiting = false;
        if (finished) return Optional.empty();
        long now = view.nowMonotonicNanos();
        if (!target.sessionId().equals(view.sessionId()) || now >= deadline) throw stop("会话已变化或工序超时");
        if (generation == null) {
            if (view.lastOutcome().isPresent()) throw stop("工序初始回执异常");
            generation = view.generation();
            openedAt = now;
            return emit("open", ActionKind.OPEN_CONTAINER, AccessCapability.OPEN, opening);
        }
        boolean resumed = !generation.equals(view.generation());
        if (pending != null) {
            ActionOutcome result = view.lastOutcome().orElseThrow(() -> stop("缺少上一步回执"));
            if (!pending.actionId().equals(result.actionId())) throw stop("回执与上一步不符");
            ActionKind previous = pending.actionKind();
            pending = null;
            if (previous == ActionKind.ATOMIC_TRANSFER) cycle.settle(result);
            if (result.state() != ActionOutcomeState.CONFIRMED) {
                if (result.state() == ActionOutcomeState.PENDING) throw stop("转移尚未结算");
                finished = true;
                return Optional.empty();
            }
            if (previous == ActionKind.CLOSE_CONTAINER) {
                finished = true;
                return Optional.empty();
            }
            ContainerSessionId actual = result.containerSessionId().orElseThrow(() -> stop("缺少绑定窗口"));
            if (!actual.taskId().equals(id) || !actual.targetRef().equals(target)
                || (window != null && !window.equals(actual))) throw stop("窗口目标或轮次发生变化");
            window = actual;
            if (previous == ActionKind.ATOMIC_TRANSFER) {
                if (cycle.phase() == MachineCycle.Phase.UNKNOWN || cycle.phase() == MachineCycle.Phase.STOPPED) {
                    throw stop("转移效果无法核实");
                }
                if (cycle.phase() == MachineCycle.Phase.COMPLETE) {
                    if (resumed) {
                        finished = true; // The pickup is confirmed but the previous window belongs to the player.
                        return Optional.empty();
                    }
                    return emit("close", ActionKind.CLOSE_CONTAINER, AccessCapability.OPEN, Collections.emptyMap());
                }
                inserted++;
            }
        }

        if (resumed) {
            if (cycle != null) cycle.resume(view.generation());
            generation = view.generation();
            openedAt = now;
            window = null;
            return emit("reopen-" + generation.value(), ActionKind.OPEN_CONTAINER, AccessCapability.OPEN, opening);
        }
        VerifiedWindow frame = view.verifiedWindow().orElseThrow(() -> stop("当前窗口没有可信的槽位映射或完整同步"));
        if (!window.equals(frame.window()) || !generation.equals(frame.generation())
            || frame.cursor().presence() != SlotPresence.EMPTY || frame.inventory().stamp().capturedAtMonotonicNanos() < openedAt
            || frame.inventory().stamp().capturedAtMonotonicNanos() > now) throw stop("窗口证据或光标状态异常");
        if (mapping == null) {
            mapping = frame.slotNumbers();
            cycle = new MachineCycle(stage, id, generation, target, physical(layout.output), view.perception(), now,
                deadline, frame.inventory());
        }
        if (!mapping.equals(frame.slotNumbers())) throw stop("槽位映射已变化");

        if (cycle.phase() == MachineCycle.Phase.LOADING) {
            validateInputs(frame);
            SlotSnapshot source = sources.get(inserted);
            return transfer(view, frame, true, layout.inputs.get(inserted), source.slotIndex(),
                source.itemKey().get(), source.count());
        }
        cycle.observe(view.perception(), now);
        if (cycle.phase() != MachineCycle.Phase.COLLECTING
            || frame.inventory().stamp().capturedAtMonotonicNanos() < cycle.outputNotBefore()) {
            waiting = true;
            return Optional.empty();
        }
        for (int index : layout.inputs) {
            if (slot(frame, index).presence() != SlotPresence.EMPTY) throw stop("输入槽仍有残留物品");
        }
        if (slot(frame, layout.output).presence() == SlotPresence.EMPTY) {
            waiting = true;
            return Optional.empty();
        }
        int destination = frame.backpack().stream().filter(s -> s.presence() == SlotPresence.EMPTY)
            .mapToInt(SlotSnapshot::slotIndex).findFirst().orElseThrow(() -> stop("背包没有空位，保留机器产物"));
        return transfer(view, frame, false, layout.output, destination, stage.recipe.output.item().get(), stage.recipe.yield);
    }

    private void validateInputs(VerifiedWindow frame) {
        if (slot(frame, layout.output).presence() != SlotPresence.EMPTY) throw stop("输出槽已有物品");
        for (int i = 0; i < layout.inputs.size(); i++) {
            SlotSnapshot current = slot(frame, layout.inputs.get(i));
            if (i < inserted) {
                SlotSnapshot loaded = sources.get(i);
                if (!current.itemKey().equals(loaded.itemKey()) || current.count() != loaded.count()) {
                    throw stop("已投原料变化，停止继续投料");
                }
            } else if (current.presence() != SlotPresence.EMPTY) throw stop("输入槽已占用");
        }
        for (int i = inserted; i < sources.size(); i++) {
            SlotSnapshot reserved = sources.get(i);
            if (!reserved.equals(frame.backpack().get(reserved.slotIndex()))) throw stop("授权来源已变化");
        }
    }

    private SlotSnapshot slot(VerifiedWindow frame, int index) {
        int number = physical(index);
        return frame.inventory().itemSlots().stream().filter(slot -> slot.slotIndex() == number).findFirst()
            .orElseThrow(() -> stop("映射的物品槽不存在"));
    }

    private int physical(int backing) {
        Integer number = mapping.get(backing);
        if (number == null) throw stop("输入或输出槽未映射");
        return number;
    }

    private Optional<ActionRequest> transfer(TaskExecutionView view, VerifiedWindow frame, boolean load,
        int backing, int playerSlot, ItemKey item, long count) {
        String step = load ? "insert-" + inserted : "extract";
        Map<String, String> params = new LinkedHashMap<>();
        params.put("protocolType", "CUSTOM_PACKET_ADAPTER");
        params.put("adapterId", opening.get("adapterId"));
        params.put("operationDirection", load ? "DIRECT_INSERT" : "DIRECT_EXTRACT");
        params.put("backingSlot", Integer.toString(backing));
        params.put(load ? "targetSlot" : "sourceSlot", Integer.toString(physical(backing)));
        params.put("playerSlot", Integer.toString(playerSlot));
        params.put("actionReference", id.value() + "-" + step);
        params.put("windowSequence", Long.toString(window.openSequence()));
        params.put("expectedItemRegistry", item.registryName());
        params.put("expectedItemMeta", Integer.toString(item.meta()));
        item.equivalenceNbt().ifPresent(tag -> {
            params.put("expectedItemNbtHash", tag.canonicalHash());
            params.put("expectedItemNbtPayload", tag.canonicalPayload());
        });
        params.put("expectedDeltaUnits", Long.toString(count));
        Optional<ActionRequest> next = emit(step, ActionKind.ATOMIC_TRANSFER,
            load ? AccessCapability.INSERT : AccessCapability.EXTRACT, params);
        cycle.expect(pending, item, count, physical(backing), view.perception(), view.nowMonotonicNanos(), frame.inventory());
        return next;
    }

    private Optional<ActionRequest> emit(String step, ActionKind kind, AccessCapability capability, Map<String, String> params) {
        EvidenceRequirement evidence = kind == ActionKind.CLOSE_CONTAINER ? EvidenceRequirement.NONE
            : new EvidenceRequirement(new LinkedHashSet<>(Arrays.asList("allowedToWork", "active", "metaTileId",
                "stuttering", "blockedSteamVent")), station.maxAgeMs(), null, false);
        pending = new ActionRequest(new ActionId(id.value() + "-" + step), id, generation, new StepId(step), pluginId(),
            kind, kind.requiredExecutionMode(), target, capability, window, evidence,
            kind == ActionKind.ATOMIC_TRANSFER ? resources : Collections.singleton(target.resourceKey()), params, deadline);
        return Optional.of(pending);
    }

    private IllegalStateException stop(String reason) {
        finished = true;
        waiting = false;
        return new IllegalStateException(reason + " " + target.position());
    }
}
