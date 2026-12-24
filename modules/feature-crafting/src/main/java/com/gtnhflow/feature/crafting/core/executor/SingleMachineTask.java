package com.gtnhflow.feature.crafting.core.executor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.HotbarState;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.VerifiedWindow;
import com.gtnhflow.api.publicapi.task.FlowTask;
import com.gtnhflow.api.publicapi.task.TaskExecutionView;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.WithdrawalService;
import com.gtnhflow.feature.crafting.core.multiblock.MachineStation;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan;
import com.gtnhflow.feature.crafting.core.singleblock.SolidSlots;

/** Serial single-block stages share one task and deadline. At most one window and one action may be active. */
public final class SingleMachineTask implements FlowTask, GateCheck {

    private final TaskId id = new TaskId(UUID.randomUUID().toString());
    private final MachineOrderPlan order;
    private final BatchInventory inventory;
    private CraftPlan.Stage stage;
    private MachineStation station;
    private TargetRef target;
    private SolidSlots layout;
    private List<SlotSnapshot> sources;
    private int batchIndex;
    private int destination;
    private long confirmed;
    private long transferVersion;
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
    private SlotSnapshot hand = SlotSnapshot.empty(0);
    private boolean waiting;
    private boolean finished;
    private final PreparationTask preparation;
    private final SupplyPlan supply;
    private StackArrangement arrangement;
    private int originalSelection = -1;
    private int temporarySelection = -1;
    private int switches;
    private boolean restoring;
    private boolean waitingForEmptyHand;
    private boolean playerSelected;
    private boolean returning;

    public SingleMachineTask(MachineOrderPlan order, Map<String, String> opening, long deadline) {
        this(order, opening, deadline, null, null);
    }

    public SingleMachineTask(MachineOrderPlan order, Map<String, String> opening, long deadline,
        SupplyPlan supply, WithdrawalService withdrawals) {

        if (supply != null && (supply.order != order || withdrawals == null)) throw new IllegalArgumentException("备料与工序不符");
        this.order = order;
        preparation = supply == null || supply.lines.isEmpty() ? null
            : new PreparationTask(id, pluginId(), supply.lines, withdrawals, Collections.emptySet());
        this.supply = supply;
        this.inventory = new BatchInventory(order);
        this.deadline = deadline;
        this.opening = Collections.unmodifiableMap(new LinkedHashMap<>(opening));
        selectBatch();
        Set<ResourceKey> keys = new LinkedHashSet<>(order.machines);
        if (preparation != null) keys.addAll(preparation.declaredResources());
        DimensionId playerDomain = new DimensionId(0);
        keys.add(new ResourceKey("player", playerDomain, "cursor"));
        keys.add(new ResourceKey("player", playerDomain, "selection"));
        for (int i = 0; i < 36; i++) keys.add(new ResourceKey("player", playerDomain, "slot:" + i));
        resources = Collections.unmodifiableSet(keys);
    }

    private void selectBatch() {
        MachineOrderPlan.Batch batch = order.batches.get(batchIndex);
        stage = batch.stage;
        station = stage.station.get();
        layout = station.model.solidSlots.get();
        target = station.controller;
        sources = inventory.sources(batch);
        inserted = 0;
        destination = -1;
        cycle = null;
    }

    public MachineOrderProgress progress(TaskSnapshot snapshot) {
        if (!id.equals(snapshot.taskId())) throw new IllegalArgumentException("任务编号不匹配");
        return new MachineOrderProgress(snapshot, order, batchIndex, confirmed);
    }

    public boolean inSession(SessionId session) {
        return target.sessionId().equals(session);
    }

    public String activity() {
        if (waitingForEmptyHand) return "等待玩家选中空格";
        if (preparing()) return preparation.activity();
        if (returning) return "正在返回并对准设备";
        if (arranging()) return "按每批用量分格";
        if (cycle == null) return waiting ? "等待设备状态更新" : "等待开窗";
        switch (cycle.phase()) {
            case LOADING: return "投料中";
            case WAITING_FOR_START: return "已放入，等待设备启动";
            case RUNNING: return "设备运行中" + cycle.progressText();
            default: return "核对收货";
        }
    }

    public TaskId taskId() { return id; }
    public String pluginId() { return "feature-crafting"; }
    public String title() { return "单机加工 " + order.batchCount() + " 批，目标 " + order.plan.root.quantity + " 件"; }
    public String ruleId() { return "single_machine"; }
    public Set<ResourceKey> declaredResources() { return resources; }
    private boolean preparing() { return preparation != null && !preparation.complete(); }
    private boolean arranging() { return arrangement != null && !arrangement.complete(); }

    public List<GateCheck> gateChecks() {
        if (!preparing() || pending != null) return Collections.singletonList(this);
        List<GateCheck> checks = new ArrayList<>(preparation.gateChecks());
        checks.add(this);
        return Collections.unmodifiableList(checks);
    }

    public boolean owns(ActionRequest request) {
        return !finished && (pending != null ? request.equals(pending) : preparing() && preparation.owns(request));
    }

    @Override
    public OptionalLong passiveWaitDeadlineNanos() {
        if (preparing() && preparation.passiveWaitDeadlineNanos().isPresent()) {
            return OptionalLong.of(Math.min(deadline, preparation.passiveWaitDeadlineNanos().getAsLong()));
        }
        return waiting ? OptionalLong.of(deadline) : OptionalLong.empty();
    }

    @Override
    public GateDecision evaluate(GateCheckContext context) {
        ActionRequest request = context.request();
        try {
            if (!owns(request)) throw new IllegalStateException("请求不属于当前工序");
            if (request.actionKind() != ActionKind.CLOSE_CONTAINER && request.actionKind() != ActionKind.SELECT_HOTBAR_SLOT) {
                boolean observeRunning = request.actionKind() == ActionKind.OPEN_CONTAINER && cycle != null
                    && (cycle.phase() == MachineCycle.Phase.RUNNING || cycle.phase() == MachineCycle.Phase.WAITING_FOR_START);
                // When away from the device, stale WAILA is expected. Recheck the identity now,
                // then require a fresh complete report before the first device interaction.
                if (!(preparing() || returning)
                    || !station.awaitingTelemetry(context.perception(), context.nowMonotonicNanos())) {
                    station.verify(context.perception(), context.nowMonotonicNanos(), !observeRunning);
                }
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
            originalSelection = view.perception().hotbar().map(HotbarState::selected).orElse(-1);
        }
        boolean resumed = !generation.equals(view.generation());
        if (resumed) temporarySelection = -1;
        if (temporarySelection >= 0 && !restoring && view.perception().hotbar()
            .filter(s -> s.selected() != temporarySelection).isPresent()) playerSelected = true;
        if (preparing() && pending == null) {
            generation = view.generation();
            if (preparation.needsEmptyHand()) {
                Optional<ActionRequest> select = emptyHand(view);
                if (select.isPresent() || waitingForEmptyHand) return select;
            }
            return prepare(view);
        }
        if (pending != null) {
            ActionOutcome result = view.lastOutcome().orElseThrow(() -> stop("缺少上一步回执"));
            if (!pending.actionId().equals(result.actionId())) throw stop("回执与上一步不符");
            ActionKind previous = pending.actionKind();
            String direction = pending.parameters().get("operationDirection");
            pending = null;
            if (previous == ActionKind.CONTAINER_CLICK && cycle != null && cycle.awaitingReceipt()) cycle.settle(result);
            if (result.state() != ActionOutcomeState.CONFIRMED) {
                if (result.state() == ActionOutcomeState.PENDING) throw stop("转移尚未结算");
                finished = true;
                return Optional.empty();
            }
            if (previous == ActionKind.SELECT_HOTBAR_SLOT) {
                if (restoring) {
                    finished = true;
                    return Optional.empty();
                }
                if (resumed) throw stop("换手期间暂停，请核对当前选中格");
                return preparing() ? prepare(view) : openWhenReady(view);
            }
            if (returning) {
                generation = view.generation();
                if (previous == ActionKind.MOVE_TO_TARGET) {
                    return emit("aim", ActionKind.LOOK_AT_TARGET, AccessCapability.VIEW, Collections.emptyMap());
                }
                if (previous != ActionKind.LOOK_AT_TARGET) throw stop("返回设备步骤不符");
                returning = false;
                return openWhenReady(view);
            }
            if (previous == ActionKind.CLOSE_CONTAINER) {
                window = null;
                mapping = null;
                if (batchIndex == order.batchCount()) {
                    HotbarState selection = view.perception().hotbar().orElse(null);
                    if (!resumed && !playerSelected && selection != null && temporarySelection == selection.selected()
                        && selection.empty() == temporarySelection && originalSelection != temporarySelection) {
                        restoring = true;
                        return select(temporarySelection, originalSelection, "restore");
                    }
                    finished = true;
                    return Optional.empty();
                }
                selectBatch();
                generation = view.generation();
                return openWhenReady(view);
            }
            ContainerSessionId actual = result.containerSessionId().orElseThrow(() -> stop("缺少绑定窗口"));
            if (!actual.taskId().equals(id) || !actual.targetRef().equals(target)
                || (window != null && !window.equals(actual))) throw stop("窗口目标或轮次发生变化");
            window = actual;
            if (previous == ActionKind.CONTAINER_CLICK) {
                if (arranging()) hand = arrangement.settle(result);
                else recordClick(result, direction);
                if ("PLACE_FROM_CURSOR".equals(direction)) {
                    if (!resumed) {
                        verifyPickup(view);
                        if (batchIndex == order.batchCount()
                            || !target.equals(order.batches.get(batchIndex).stage.station.get().controller)) {
                            return emit("close", ActionKind.CLOSE_CONTAINER, AccessCapability.OPEN, Collections.emptyMap());
                        }
                    } else if (batchIndex == order.batchCount()) {
                        // The motor settled before the pause. Never touch the surrendered window.
                        finished = true;
                        return Optional.empty();
                    }
                    if (resumed) mapping = null;
                    selectBatch();
                }
            }
        }

        if (resumed) {
            if (hand.count() != 0) throw stop("暂停时临时持物已交给玩家，请手动核对");
            if (cycle != null) cycle.resume(view.generation());
            generation = view.generation();
            window = null;
        }
        if (window == null) return openWhenReady(view);
        VerifiedWindow frame = frame(view);
        if (mapping == null) mapping = frame.slotNumbers();
        if (!mapping.equals(frame.slotNumbers())) throw stop("槽位映射已变化");
        if (supply != null && arrangement == null) {
            arrangement = new StackArrangement(supply, preparation == null ? Collections.emptyMap() : preparation.receipts());
        }
        if (arranging()) {
            validateInputs(frame);
            Map<String, String> params = arrangement.next(frame);
            return emit("sort-" + arrangement.index(), ActionKind.CONTAINER_CLICK, AccessCapability.INSERT, params);
        }
        inventory.verify(frame);
        if (cycle == null) {
            cycle = new MachineCycle(stage, id, generation, target, physical(layout.output), view.perception(), now,
                deadline, frame.inventory());
        }

        if (cycle.phase() == MachineCycle.Phase.LOADING) {
            validateInputs(frame);
            if (inserted == 0 && hand.count() == 0 && sources.stream().noneMatch(s -> s.slotIndex() >= 9)
                && frame.backpack().stream().noneMatch(s -> s.slotIndex() >= 9 && s.presence() == SlotPresence.EMPTY)) {
                throw stop("主背包没有空格接收成品，保留快捷栏");
            }
            SlotSnapshot source = sources.get(inserted);
            boolean pickup = hand.count() == 0;
            if (!pickup && !SlotSnapshot.empty(source.slotIndex()).equals(frame.backpack().get(source.slotIndex()))) {
                throw stop("投料前原背包格已变化");
            }
            return click(view, frame, pickup ? "PICKUP_PLAYER" : "PLACE_IN_SLOT",
                pickup ? source.slotIndex() : physical(layout.inputs.get(inserted)), source.itemKey().get(), source.count());
        }
        if (cycle.phase() == MachineCycle.Phase.COMPLETE) {
            if (hand.count() == 0 || slot(frame, layout.output).presence() != SlotPresence.EMPTY
                || frame.backpack().get(destination).presence() != SlotPresence.EMPTY) throw stop("收货暂存状态已变化");
            return click(view, frame, "PLACE_FROM_CURSOR", destination, stage.recipe.output.item().get(), stage.recipe.yield);
        }
        if (station.awaitingTelemetry(view.perception(), now)) {
            waiting = true;
            return Optional.empty();
        }
        cycle.observe(view.perception(), now);
        if (cycle.phase() != MachineCycle.Phase.COLLECTING
            || frame.inventory().stamp().capturedAtMonotonicNanos() < cycle.outputNotBefore()) {
            waiting = true;
            return Optional.empty();
        }
        // A delayed input-slot clear is not a completion signal. Each following batch rechecks all inputs.
        if (slot(frame, layout.output).presence() == SlotPresence.EMPTY) {
            waiting = true;
            return Optional.empty();
        }
        // Prefer a vacated source. In particular, avoid filling the player's empty selected hand before a later open.
        destination = sources.stream().mapToInt(SlotSnapshot::slotIndex)
            .filter(index -> index >= 9 && frame.backpack().get(index).presence() == SlotPresence.EMPTY).findFirst()
            .orElseGet(() -> frame.backpack().stream().filter(s -> s.slotIndex() >= 9 && s.presence() == SlotPresence.EMPTY)
                .mapToInt(SlotSnapshot::slotIndex).findFirst()
                .orElseThrow(() -> stop("主背包没有空位，产物保留在设备中")));
        return click(view, frame, "PICKUP_TO_CURSOR", physical(layout.output), stage.recipe.output.item().get(), stage.recipe.yield);
    }

    private Optional<ActionRequest> prepare(TaskExecutionView view) {
        Optional<ActionRequest> next = preparation.nextAction(view);
        if (!preparation.complete()) return next;
        generation = view.generation();
        returning = true;
        return emit("return", ActionKind.MOVE_TO_TARGET, AccessCapability.VIEW, Collections.emptyMap());
    }

    private void recordClick(ActionOutcome result, String direction) {
        if (cycle.phase() == MachineCycle.Phase.UNKNOWN || cycle.phase() == MachineCycle.Phase.STOPPED) {
            throw stop("转移效果无法核实");
        }
        if ("PLACE_IN_SLOT".equals(direction)) {
            hand = SlotSnapshot.empty(0);
            inserted++;
            return;
        }
        if ("PICKUP_TO_CURSOR".equals(direction)) {
            if (cycle.phase() != MachineCycle.Phase.COMPLETE) throw stop("设备产物尚未核实");
            hand = SlotSnapshot.occupied(0, stage.recipe.output.item().get(), stage.recipe.yield);
            return;
        }
        boolean collected = "PLACE_FROM_CURSOR".equals(direction);
        int changedSlot = collected ? destination : sources.get(inserted).slotIndex();
        if (!result.affectedResources().contains(new ResourceKey("player", new DimensionId(0), "slot:" + changedSlot))) {
            throw stop("转移回执缺少指定背包格");
        }
        if (!collected) {
            SlotSnapshot source = sources.get(inserted);
            if (!"PICKUP_PLAYER".equals(direction) || result.verifiedUnits() != source.count()) throw stop("取料数量不符");
            inventory.pickedUp(source);
            hand = SlotSnapshot.occupied(0, source.itemKey().get(), source.count());
            return;
        }
        if (result.verifiedUnits() != stage.recipe.yield || result.verifiedUnits() != hand.count()) throw stop("实收数量不符");
        hand = SlotSnapshot.empty(0);
        inventory.received(order.batches.get(batchIndex), destination);
        if (stage.recipe.output.equals(order.plan.root.material)) {
            confirmed = Math.addExact(confirmed, cycle.received());
        }
        batchIndex++;
    }

    private void verifyPickup(TaskExecutionView view) {
        VerifiedWindow after = frame(view);
        if (after.inventory().stamp().version() <= transferVersion
            || !mapping.equals(after.slotNumbers()) || slot(after, layout.output).presence() != SlotPresence.EMPTY) {
            throw stop("缺少本次收货后的输出槽同步");
        }
        inventory.verify(after);
    }

    private Optional<ActionRequest> emptyHand(TaskExecutionView view) {
        HotbarState selection = view.perception().hotbar().orElse(null);
        waitingForEmptyHand = false;
        if (selection == null || selection.selected() == selection.empty()) return Optional.empty();
        if (selection.empty() < 0) throw stop("没有空快捷栏格，不会挪动已有物品");
        int from = temporarySelection < 0 ? originalSelection : temporarySelection;
        if (playerSelected || from != selection.selected()) {
            waitingForEmptyHand = true;
            waiting = true;
            return Optional.empty();
        }
        temporarySelection = selection.empty();
        return select(from, temporarySelection, "empty");
    }

    private Optional<ActionRequest> select(int from, int to, String mode) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("selectionMode", mode);
        params.put("selectedBefore", Integer.toString(from));
        params.put("hotbarSlot", Integer.toString(to));
        return emit("select-" + (++switches), ActionKind.SELECT_HOTBAR_SLOT, AccessCapability.SELECT_HOTBAR, params);
    }

    private Optional<ActionRequest> openWhenReady(TaskExecutionView view) {
        Optional<ActionRequest> select = emptyHand(view);
        if (select.isPresent() || waitingForEmptyHand) return select;
        if (station.awaitingTelemetry(view.perception(), view.nowMonotonicNanos())) {
            waiting = true;
            return Optional.empty();
        }
        openedAt = view.nowMonotonicNanos();
        return emit("open-" + generation.value(), ActionKind.OPEN_CONTAINER, AccessCapability.OPEN, opening);
    }

    private VerifiedWindow frame(TaskExecutionView view) {
        VerifiedWindow frame = view.verifiedWindow().orElseThrow(() -> stop("当前窗口没有可信的槽位映射或完整同步"));
        long captured = frame.inventory().stamp().capturedAtMonotonicNanos();
        if (!window.equals(frame.window()) || !generation.equals(frame.generation())
            || !hand.equals(frame.cursor()) || captured < openedAt
            || captured > view.nowMonotonicNanos()) throw stop("窗口证据或光标状态异常");
        return frame;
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

    private Optional<ActionRequest> click(TaskExecutionView view, VerifiedWindow frame, String direction,
        int slot, ItemKey item, long count) {
        boolean input = "PICKUP_PLAYER".equals(direction) || "PLACE_IN_SLOT".equals(direction);
        boolean pickup = direction.startsWith("PICKUP_");
        transferVersion = frame.inventory().stamp().version();
        Map<String, String> params = new LinkedHashMap<>();
        params.put("protocolType", "VANILLA_CONTAINER_S32");
        params.put("clickMode", "0");
        params.put("clickButton", "0");
        params.put("operationDirection", direction);
        params.put(pickup ? "sourceSlot" : "targetSlot", Integer.toString(slot));
        if (input && pickup) params.put("inputSlot", Integer.toString(physical(layout.inputs.get(inserted))));
        if (input && !pickup) params.put("playerSlot", Integer.toString(sources.get(inserted).slotIndex()));
        params.put("expectedItemRegistry", item.registryName());
        params.put("expectedItemMeta", Integer.toString(item.meta()));
        item.equivalenceNbt().ifPresent(tag -> {
            params.put("expectedItemNbtHash", tag.canonicalHash());
            params.put("expectedItemNbtPayload", tag.canonicalPayload());
        });
        params.put("expectedDeltaUnits", Long.toString(count));
        Optional<ActionRequest> next = emit(direction + "-" + inserted, ActionKind.CONTAINER_CLICK,
            input ? AccessCapability.INSERT : AccessCapability.EXTRACT, params);
        if ("PLACE_IN_SLOT".equals(direction) || "PICKUP_TO_CURSOR".equals(direction)) {
            cycle.expect(pending, item, count, slot, view.perception(), view.nowMonotonicNanos(), frame.inventory());
        }
        return next;
    }

    private Optional<ActionRequest> emit(String step, ActionKind kind, AccessCapability capability, Map<String, String> params) {
        step = batchIndex + "-" + step;
        EvidenceRequirement evidence = kind == ActionKind.CLOSE_CONTAINER || kind == ActionKind.SELECT_HOTBAR_SLOT || returning ? EvidenceRequirement.NONE
            : new EvidenceRequirement(new LinkedHashSet<>(Arrays.asList("allowedToWork", "active", "metaTileId",
                "stuttering", "blockedSteamVent")), station.maxAgeMs(), null, false);
        pending = new ActionRequest(new ActionId(id.value() + "-" + step), id, generation, new StepId(step), pluginId(),
            kind, kind.requiredExecutionMode(), target, capability, window, evidence,
            Collections.singleton(target.resourceKey()), params, deadline);
        return Optional.of(pending);
    }

    private IllegalStateException stop(String reason) {
        finished = true;
        waiting = false;
        return new IllegalStateException(reason + " " + target.position());
    }
}
