package com.gtnhflow.feature.crafting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsReporter;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.task.FlowPlugin;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.WithdrawalService;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiPanelModel;
import com.gtnhflow.api.publicapi.ui.UiProgress;
import com.gtnhflow.api.publicapi.ui.UiViewHandle;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.feature.crafting.adapter.GtMachineCatalog;
import com.gtnhflow.feature.crafting.adapter.GtRecipeSource;
import com.gtnhflow.feature.crafting.adapter.SingleMachineProtocol;
import com.gtnhflow.feature.crafting.core.executor.MachineOrderPlan;
import com.gtnhflow.feature.crafting.core.executor.MachineOrderProgress;
import com.gtnhflow.feature.crafting.core.executor.PreparationTask;
import com.gtnhflow.feature.crafting.core.executor.SingleMachineTask;
import com.gtnhflow.feature.crafting.core.executor.SupplyPlan;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBindings;
import com.gtnhflow.feature.crafting.core.multiblock.MachineCatalog;
import com.gtnhflow.feature.crafting.core.multiblock.MachineStation;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan;
import com.gtnhflow.feature.crafting.core.planner.CraftingPlanner;
import com.gtnhflow.feature.crafting.core.planner.Material;
import com.gtnhflow.feature.crafting.core.planner.Recipe;
import com.gtnhflow.feature.crafting.core.planner.RoutePolicy;
import com.gtnhflow.feature.crafting.ui.CraftingPage;

/** Client-thread entry point. Preview is read-only and never starts a task. */
public final class CraftingPlugin implements FlowPlugin {

    private static final String ID = "feature-crafting";
    private final Function<DiagnosticsReporter, CraftingPlanner> recipeSource;
    private CraftingPlanner planner;
    private SessionId indexedSession;
    private final long maxAgeMs;
    private final Supplier<WorldKey> activeProfile;
    private final MachineCatalog catalog;
    private MachineBindings bindings;
    private SingleMachineTask production;
    private PreparationTask preparation;
    private MachineOrderPlan pendingOrder;
    private SupplyPlan pendingSupply;
    private FlowPluginContext context;
    private CraftPlan preview;
    private PlanningInventory inventory;

    /** Registration is inert. Build the read-only index on the first explicit request of a session. */
    public static CraftingPlugin forClient(Supplier<WorldKey> profile) {
        GtRecipeSource source = new GtRecipeSource();
        return new CraftingPlugin(sink -> source.snapshot(100_000, sink)
            .orElseThrow(() -> new IllegalStateException("未取得完整的设备配方索引")),
            5_000, Objects.requireNonNull(profile), new GtMachineCatalog());
    }

    public CraftingPlugin(CraftingPlanner planner, long maxAgeMs) {
        this(planner, maxAgeMs, null, new GtMachineCatalog());
    }

    public CraftingPlugin(CraftingPlanner planner, long maxAgeMs, Supplier<WorldKey> activeProfile) {
        this(planner, maxAgeMs, Objects.requireNonNull(activeProfile), new GtMachineCatalog());
    }

    /** The host supplies its current world key, never an execution credential from a UI command. */
    public CraftingPlugin(CraftingPlanner planner, long maxAgeMs, Supplier<WorldKey> activeProfile,
        MachineCatalog catalog) {
        this(ignored -> planner, maxAgeMs, activeProfile, catalog);
        Objects.requireNonNull(planner);
    }

    private CraftingPlugin(Function<DiagnosticsReporter, CraftingPlanner> source, long maxAgeMs,
        Supplier<WorldKey> activeProfile, MachineCatalog catalog) {
        this.recipeSource = source;
        this.activeProfile = activeProfile;
        this.catalog = Objects.requireNonNull(catalog);
        if (maxAgeMs <= 0) throw new IllegalArgumentException("库存有效期必须为正");
        this.maxAgeMs = maxAgeMs;
    }

    @Override
    public String pluginId() {
        return ID;
    }

    @Override
    public String displayNameKey() {
        return "gtnhflow.feature.crafting";
    }

    @Override
    public void onEnable(FlowPluginContext context) {
        if (this.context != null) throw new IllegalStateException("合成插件已启用");
        this.context = Objects.requireNonNull(context);
        if (activeProfile != null) {
            bindings = new MachineBindings(ID, context.configService(), activeProfile, context.worldPerception(),
                catalog, maxAgeMs);
        }
    }

    @Override
    public void onDisable() {
        pendingSupply = null;
        pendingOrder = null;
        planner = null;
        indexedSession = null;
        production = null;
        preparation = null;
        bindings = null;
        preview = null;
        inventory = null;
        context = null;
    }

    public UiEntryKey installTerminal(Supplier<Optional<TargetRef>> pointed, Supplier<List<SlotSnapshot>> bag,
        LongSupplier clock) {
        requireActive();
        UiEntryKey key = new UiEntryKey(ID, "terminal");
        context.uiSlotRegistry().register(new UiSlotRegistration(key, UiSlotKind.NAVIGATION, "合成终端", 10,
            (kit, channel) -> new CraftingPage(key, bag, new TerminalOrders(this, pointed, bag, clock),
                () -> latestOrder().isPresent() ? orderStatus() : "",
                code -> report(code, "面板请求未执行", DiagSeverity.WARN))));
        UiEntryKey progress = new UiEntryKey(pluginId(), "progress");
        context.uiSlotRegistry().register(new UiSlotRegistration(progress, UiSlotKind.STATUS_HUD, "订单", 10,
            (kit, channel) -> new UiViewHandle() {
                private UiPanelModel last;
                public UiEntryKey entryKey() { return progress; }
                public UiPanelModel panel() {
                    Optional<UiProgress> value = latestOrder().map(row -> new UiProgress(row.task.taskId(),
                        row.product.item().orElse(null), row.received, row.expected, orderStatus()));
                    if (last == null || !last.progress().equals(value)) {
                        last = UiPanelModel.status(last == null ? com.gtnhflow.api.publicapi.id.AsyncRequestVersion.INITIAL
                            : last.version().next(), value.orElse(null));
                    }
                    return last;
                }
                public void onDispose() { last = null; }
            }));
        return key;
    }

    MachineOrderPlan pendingOrder() { return pendingOrder; }

    Map<ItemKey, Long> displayStock() {
        requireActive();
        return context.worldPerception().summarizeConservativeStock(context.worldPerception().currentDimensionId(),
            TelemetrySource.HOLO_CACHE, WithdrawalService.DISPLAY_AGE_MS).safeItemCounts();
    }

    CraftingPlanner catalogForDisplay() {
        requireActive();
        return planner();
    }

    void discardOrder(MachineOrderPlan draft) {
        if (pendingOrder == draft) {
            pendingOrder = null;
            pendingSupply = null;
        }
    }

    public Map<BlockPos3, MachineBinding> machines() {
        return bindingOperation(() -> bindings.list());
    }

    public MachineBinding bindMachine(TargetRef controller, Map<TargetRef, MachineBinding.Role> ports, long nowNanos) {
        return bindingOperation(() -> {
            invalidateSelection();
            MachineBinding saved = bindings.bind(controller, ports, nowNanos);
            report("MACHINE_BOUND", "已绑定机器 " + saved.position, DiagSeverity.INFO);
            return saved;
        });
    }

    public void unbindMachine(BlockPos3 position) {
        bindingOperation(() -> {
            invalidateSelection();
            bindings.remove(position);
            report("MACHINE_UNBOUND", "已解除机器绑定 " + position, DiagSeverity.INFO);
            return null;
        });
    }

    private void invalidateSelection() {
        pendingSupply = null;
        pendingOrder = null;
        if (!context.taskKernel().activeTasks().isEmpty()) throw new IllegalStateException("请先核对正在执行的任务");
        preview = null;
        inventory = null;
    }

    private <T> T bindingOperation(Supplier<T> operation) {
        requireActive();
        if (bindings == null) throw refuse("PROFILE_UNAVAILABLE", "未接入世界档案，无法核对机器绑定");
        try {
            return operation.get();
        } catch (IllegalStateException | IllegalArgumentException failure) {
            report("MACHINE_REJECTED", failure.getMessage(), DiagSeverity.WARN);
            throw failure;
        }
    }

    public CraftPlan previewBound(Material target, long amount, RoutePolicy policy, Set<BlockPos3> selected,
        int budget, long nowNanos) {
        pendingOrder = null;
        preview = null;
        inventory = null;
        RoutePolicy bound = bindingOperation(() -> policy.withMachines(bindings.select(selected, nowNanos)));
        return preview(target, amount, bound, budget, nowNanos);
    }

    /** One additional batch. The caller selects specific whole stacks, never the player's inventory at large. */
    public TaskSnapshot submitSingleMachine(BlockPos3 position, Material product, RoutePolicy preferences,
        List<SlotSnapshot> approved, int budget, long now, long deadline) {
        MachineOrderPlan order = previewMachineOrder(Collections.singleton(position), product, 1, preferences,
            approved, budget, now);
        if (order.batchCount() != 1) {
            pendingOrder = null;
            throw refuse("MULTIPLE_BATCHES", "请先备齐这一步的全部原料，或明确确认多批订单");
        }
        return submitMachineOrder(order, now, deadline);
    }

    /** Dry-run all batches against only the selected exact player stacks. Never dispatch from preview. */
    public MachineOrderPlan previewMachineOrder(Set<BlockPos3> positions, Material product, long amount,
        RoutePolicy preferences, List<SlotSnapshot> approved, int budget, long now) {
        return bindingOperation(() -> {
            invalidateSelection();
            if (approved.isEmpty() || approved.size() > 36) {
                throw new IllegalArgumentException("请明确选择要使用的背包来源");
            }
            List<SlotSnapshot> inputs = new ArrayList<>(approved);
            Map<ResourceKey, Map<Material, Long>> stock = new LinkedHashMap<>();
            for (SlotSnapshot slot : inputs) {
                if (slot.presence() != SlotPresence.OCCUPIED || slot.slotIndex() >= 36 || slot.count() > 64) {
                    throw new IllegalArgumentException("背包来源未核实");
                }
                ResourceKey key = new ResourceKey("player", new DimensionId(0), "slot:" + slot.slotIndex());
                if (stock.put(key, Collections.singletonMap(Material.item(slot.itemKey().get()), slot.count())) != null) {
                    throw new IllegalArgumentException("背包槽位重复");
                }
            }
            RoutePolicy bound = preferences.withMachines(bindings.select(positions, now));
            CraftPlan plan = planner().planWholeStacks(product, amount, stock, bound, budget);
            if (!plan.ready()) {
                if (plan.root.status == CraftPlan.Status.BLOCKED && !plan.root.candidates.isEmpty()) {
                    throw new IllegalArgumentException(plan.root.explanation);
                }
                throw new IllegalStateException(plan.root.explanation);
            }
            MachineOrderPlan result = new MachineOrderPlan(plan, inputs, budget);
            report("ORDER_PREVIEW", "共 " + result.batchCount() + " 批，预计新增 " + result.expected + " 件", DiagSeverity.INFO);
            pendingOrder = result;
            return result;
        });
    }

    /** Accept the exact latest preview once. Re-binding a target invalidates old choices. */
    public TaskSnapshot submitMachineOrder(MachineOrderPlan order, long now, long deadline) {
        return bindingOperation(() -> {
            if (order == null || pendingOrder != order) throw new IllegalStateException("订单预览已失效，请重新核对");
            SupplyPlan supply = pendingSupply;
            invalidateSelection();
            if (deadline <= now) throw new IllegalArgumentException("订单截止时间已过");
            Set<MachineStation> machines = new HashSet<>();
            for (CraftPlan.Stage stage : order.plan.stages) machines.add(stage.station.get());
            verifyMachines(order.plan, machines, now);
            if (supply != null) supply.recheck(context.worldPerception());
            production = new SingleMachineTask(order, SingleMachineProtocol.open(), deadline,
                supply, supply == null ? null : context.withdrawals());
            return context.taskKernel().submitTask(production);
        });
    }

    public Optional<MachineOrderProgress> latestOrder() {
        requireActive();
        if (production == null || !production.inSession(context.worldPerception().currentSessionId())) return Optional.empty();
        return context.taskKernel().taskSnapshot(production.taskId()).map(production::progress);
    }

    public String orderStatus() {
        return latestOrder().map(progress -> {
            String status;
            switch (progress.task.state()) {
                case SUCCEEDED: status = "加工完成"; break;
                case FAILED:
                    String reason = progress.task.terminalReasonCode().orElse("");
                    status = reason.contains("PROTECTED_STACK") ? "为保护未选物品已停止" : "停止 " + reason;
                    break;
                case PAUSED: status = "已暂停，请核对临时持物和窗口"; break;
                case RECONCILING: status = "效果未知，请核对设备与背包，未自动重发"; break;
                case CANCELLED: status = "已取消"; break;
                default: status = production.activity();
            }
            return status + "，" + progress.product + " 实收 " + progress.received + " / " + progress.expected;
        }).orElse("当前会话没有加工任务");
    }

    /** Local single-batch entry. The host supplies immutable snapshots of only the chosen slots. */
    public String previewAt(TargetRef target, List<SlotSnapshot> chosen, long now) {
        return bindingOperation(() -> {
            invalidateSelection();
            Set<BlockPos3> positions = Collections.singleton(target.position());
            MachineStation station = bindings.select(positions, now).values().iterator().next();
            if (!target.equals(station.controller)) throw new IllegalStateException("机器实例已变化，请重新绑定");
            Recipe recipe = planner().uniqueBatch(station, chosen);
            RoutePolicy policy = new RoutePolicy(Collections.emptyList(), Collections.emptySet(),
                Collections.singletonMap(recipe.output, recipe.id), Collections.emptySet(), Collections.emptyMap(),
                Collections.emptyMap());
            MachineOrderPlan order = previewMachineOrder(positions, recipe.output, recipe.yield, policy, chosen, 4096, now);
            if (order.batchCount() != 1 || order.plan.stages.get(0).recipe != recipe) {
                pendingOrder = null;
                throw new IllegalStateException("未得到唯一的单批工序");
            }
            return recipe.output + " × " + order.expected;
        });
    }

    public boolean supportsSource(TargetRef ref) {
        requireActive();
        return SupplyPlan.supported(context.worldPerception(), ref);
    }

    public List<SlotSnapshot> reservedBeforePickup() {
        if (pendingSupply == null || pendingSupply.order != pendingOrder) throw new IllegalStateException("请重新预览");
        return pendingSupply.before;
    }

    public String previewSupplied(TargetRef target, Material output, long amount, List<SlotSnapshot> bag, long now) {
        return bindingOperation(() -> {
            invalidateSelection();
            Map<String, MachineStation> selected = bindings.select(Collections.singleton(target.position()), now);
            MachineStation station = selected.values().iterator().next();
            if (!station.controller.equals(target)) throw new IllegalStateException("机器实例已变化，请重新绑定");
            RoutePolicy policy = new RoutePolicy(Collections.emptyList(), Collections.emptySet(), Collections.emptyMap(),
                Collections.emptySet(), Collections.emptyMap(), Collections.emptyMap()).withMachines(selected);
            SupplyPlan plan = SupplyPlan.preview(planner(), station, output, amount, bag, policy, context.worldPerception(), 4096);
            pendingSupply = plan;
            pendingOrder = plan.order;
            report("SUPPLY_PREVIEW", "已核对备料与加工批次 " + plan.order.batchCount(), DiagSeverity.INFO);
            return plan.describe();
        });
    }

    public TaskSnapshot startAt(TargetRef target, long now) {
        MachineOrderPlan order = pendingOrder;
        if (order == null || (order.batchCount() != 1 && pendingSupply == null)
            || !target.equals(order.plan.stages.get(0).station.get().controller)) {
            pendingOrder = null;
            pendingSupply = null;
            throw refuse("STALE_PLAN", "请先在同一台机器上预览单批工序");
        }
        return submitMachineOrder(order, now, Math.addExact(now, 300_000_000_000L));
    }

    /** Pure predicate for the host to bind to G02 when the protocol has passed field acceptance. */
    public Optional<String> rejectionReason(ActionRequest request) {
        if (!ID.equals(request.pluginId())) return Optional.of("PLUGIN_MISMATCH");
        if (production != null && production.owns(request)) return Optional.empty();
        if (preparation != null && preparation.owns(request)) return Optional.empty();
        return Optional.of("UNSUPPORTED_CONTAINER");
    }

    public CraftPlan preview(Material target, long amount, RoutePolicy policy, int budget, long nowNanos) {
        requireActive();
        pendingOrder = null;
        preview = null;
        inventory = null;
        try {
            PlanningInventory stock = capture(nowNanos);
            Map<ResourceKey, SnapshotStamp> stamps = new LinkedHashMap<>();
            stock.sources.forEach((key, source) -> stamps.put(key, source.stamp()));
            CraftPlan plan = planner().plan(target, amount, stock.stock, policy, budget, stamps);
            report("PLAN_" + plan.root.status.name(), plan.root.explanation,
                plan.ready() ? DiagSeverity.INFO : DiagSeverity.WARN);
            inventory = stock;
            preview = plan;
            return plan;
        } catch (RuntimeException failure) {
            report("PLAN_FAILED", "规划失败，无法确认配方或库存", DiagSeverity.ERROR);
            throw failure;
        }
    }

    private void verifyMachines(CraftPlan selection, Set<MachineStation> machines, long now) {
        Set<BlockPos3> selected = new HashSet<>();
        machines.forEach(machine -> selected.add(machine.controller.position()));
        Map<String, MachineStation> current = bindings.select(selected, now);
        for (CraftPlan.Stage stage : selection.stages) {
            MachineStation planned = stage.station.get();
            MachineStation live = current.get(stage.recipe.requirement.type);
            if (live == null || !planned.profile.equals(live.profile) || !planned.targets.equals(live.targets)
                || !live.accepts(stage.recipe)) throw new IllegalStateException("机器绑定已变化，请重新规划");
            planned.verify(context.worldPerception(), now, true);
        }
    }

    /** Submit at most once for this exact preview. No stale selection can be revived by re-enabling. */
    public TaskSnapshot submitPreparation(CraftPlan selection, long nowNanos) {
        requireActive();
        if (selection == null || selection != preview) throw refuse("STALE_PLAN", "计划已失效，请重新规划");
        PlanningInventory before = inventory;
        preview = null;
        inventory = null;
        if (!selection.ready() && selection.root.status != CraftPlan.Status.ESTIMATE) {
            throw refuse("PLAN_INCOMPLETE", selection.root.status.message);
        }
        Set<MachineStation> machines = new HashSet<>();
        for (CraftPlan.Stage stage : selection.stages) {
            if (stage.recipe.output.isFluid() || stage.recipe.inputs.stream().anyMatch(i -> i.material.isFluid())) {
                throw refuse("UNSUPPORTED_TRANSFER", "流体装卸路径尚未通过实机验证");
            }
            if (bindings != null && !stage.station.isPresent()) {
                throw refuse("MACHINE_UNBOUND", "请先指定本次工序使用的机器");
            }
            stage.station.ifPresent(machines::add);
        }
        if (!machines.isEmpty()) {
            bindingOperation(() -> {
                verifyMachines(selection, machines, nowNanos);
                return null;
            });
        }
        if (!context.taskKernel().activeTasks().isEmpty()) throw refuse("ORDER_ACTIVE", "请先核对已有备料任务");
        PlanningInventory current = capture(nowNanos);
        if (!current.session.equals(before.session) || !current.dimension.equals(before.dimension)) {
            throw refuse("STALE_SESSION", "会话或维度已变化，请重新规划");
        }
        List<SupplyPlan.Line> requests = new ArrayList<>();
        Set<Material> seen = new HashSet<>();
        for (Map.Entry<ResourceKey, Map<Material, Long>> source : selection.reservations.entrySet()) {
            ResourceKey key = source.getKey();
            ContainerInventorySnapshot previous = before.sources.get(key);
            ContainerInventorySnapshot live = current.sources.get(key);
            if (live == null || !live.targetRef().equals(previous.targetRef())
                || (previous.slotOrderTrusted() && !live.slotOrderTrusted())
                || live.stamp().version() < previous.stamp().version()
                || live.stamp().capturedAtMonotonicNanos() < previous.stamp().capturedAtMonotonicNanos()
                || (live.stamp().version() == previous.stamp().version() && !live.equals(previous))) {
                throw refuse("SOURCE_CHANGED", "原料来源已失效，请重新规划");
            }
            if (!context.worldPerception().evaluateSpatialAccess(live.targetRef(), AccessCapability.OPEN).allowed()
                || !context.worldPerception().evaluateSpatialAccess(live.targetRef(), AccessCapability.EXTRACT).allowed()) {
                throw refuse("ACCESS_DENIED", "原料来源缺少打开或取出权限 " + live.targetRef().position());
            }
            for (Map.Entry<Material, Long> entry : source.getValue().entrySet()) {
                Material material = entry.getKey();
                long quantity = entry.getValue();
                if (material.isFluid() || !seen.add(material)) {
                    throw refuse("UNSUPPORTED_TRANSFER", "同一物品须由一个已授权来源供足");
                }
                StorageWithdrawalRequest request = new StorageWithdrawalRequest(
                    live.targetRef(), live.stamp(), material.item().get(), quantity);
                if (current.stock.get(key).getOrDefault(material, 0L) < quantity
                    || !request.matchesSelection(live, nowNanos, maxAgeMs)
                    || live.stamp().telemetrySource() == TelemetrySource.CONTAINER_SYNC) {
                    throw refuse("STOCK_CHANGED", "库存不足或窗口未关闭，请重新查看库存");
                }
                requests.add(new SupplyPlan.Line(request, context.worldPerception().storagePort(live.targetRef())
                    .orElseThrow(() -> refuse("UNSUPPORTED_CONTAINER", "来源类型已失效")), Collections.emptyList()));
            }
        }
        if (requests.isEmpty()) throw refuse("NO_WITHDRAWAL", "没有可执行的备料步骤");
        preparation = new PreparationTask(new TaskId(UUID.randomUUID().toString()),
            ID, requests, context.withdrawals(), machines);
        return context.taskKernel().submitTask(preparation);
    }

    private CraftingPlanner planner() {
        SessionId session = context.worldPerception().currentSessionId();
        if (session == null) throw new IllegalStateException("没有活动会话");
        if (!session.equals(indexedSession)) {
            planner = recipeSource.apply(context.diagnosticsSink());
            indexedSession = session;
        }
        return planner;
    }

    private PlanningInventory capture(long now) {
        return new PlanningInventory(context.worldPerception(), now, maxAgeMs,
            (code, message) -> report(code, message, DiagSeverity.WARN));
    }

    private void requireActive() {
        if (context == null) throw new IllegalStateException("合成插件未启用");
    }

    private IllegalStateException refuse(String code, String message) {
        report(code, message, DiagSeverity.WARN);
        return new IllegalStateException(message);
    }

    private void report(String code, String message, DiagSeverity severity) {
        context.diagnosticsSink().record(DiagnosticsEvent.builder(code, ID, DiagCategory.ACTION_TRACE, severity)
            .reasonCode(code).message(message).build());
    }
}
