package com.gtnhflow.feature.crafting;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.task.FlowPlugin;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.feature.crafting.adapter.ChestProtocol;
import com.gtnhflow.feature.crafting.core.executor.PreparationTask;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan;
import com.gtnhflow.feature.crafting.core.planner.CraftingPlanner;
import com.gtnhflow.feature.crafting.core.planner.Material;
import com.gtnhflow.feature.crafting.core.planner.RoutePolicy;

/** Client-thread entry point. Preview is read-only and never starts a task. */
public final class CraftingPlugin implements FlowPlugin {

    private static final String ID = "feature-crafting";
    private final CraftingPlanner planner;
    private final long maxAgeMs;
    private FlowPluginContext context;
    private CraftPlan preview;
    private PlanningInventory inventory;

    public CraftingPlugin(CraftingPlanner planner, long maxAgeMs) {
        this.planner = Objects.requireNonNull(planner);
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
    }

    @Override
    public void onDisable() {
        preview = null;
        inventory = null;
        context = null;
    }

    /** Pure predicate for the host to bind to G02 when the protocol has passed field acceptance. */
    public Optional<String> rejectionReason(ActionRequest request) {
        return ID.equals(request.pluginId()) ? ChestProtocol.rejection(request) : Optional.of("PLUGIN_MISMATCH");
    }

    public CraftPlan preview(Material target, long amount, RoutePolicy policy, int budget, long nowNanos) {
        requireActive();
        preview = null;
        inventory = null;
        try {
            PlanningInventory stock = capture(nowNanos);
            Map<ResourceKey, SnapshotStamp> stamps = new LinkedHashMap<>();
            stock.sources.forEach((key, source) -> stamps.put(key, source.stamp()));
            CraftPlan plan = planner.plan(target, amount, stock.stock, policy, budget, stamps);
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
        for (CraftPlan.Stage stage : selection.stages) {
            if (stage.recipe.output.isFluid() || stage.recipe.inputs.stream().anyMatch(i -> i.material.isFluid())) {
                throw refuse("UNSUPPORTED_TRANSFER", "流体装卸路径尚未通过实机验证");
            }
        }
        if (!context.taskKernel().activeTasks().isEmpty()) throw refuse("ORDER_ACTIVE", "请先核对已有备料任务");
        PlanningInventory current = capture(nowNanos);
        if (!current.session.equals(before.session) || !current.dimension.equals(before.dimension)) {
            throw refuse("STALE_SESSION", "会话或维度已变化，请重新规划");
        }
        List<StorageWithdrawalRequest> requests = new ArrayList<>();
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
                    throw refuse("UNSUPPORTED_TRANSFER", "当前仅支持单来源的整堆物品备料");
                }
                StorageWithdrawalRequest request = new StorageWithdrawalRequest(
                    live.targetRef(), live.stamp(), material.item().get(), quantity);
                if (current.stock.get(key).getOrDefault(material, 0L) < quantity
                    || !request.matchesSelection(live, nowNanos, maxAgeMs)
                    || (live.stamp().telemetrySource() == TelemetrySource.CONTAINER_SYNC
                        && !request.uniqueWholeStackSlot(live, nowNanos, maxAgeMs).isPresent())) {
                    throw refuse("STOCK_CHANGED", "库存不足或缺少唯一匹配的整堆来源");
                }
                requests.add(request);
            }
        }
        if (requests.isEmpty()) throw refuse("NO_WITHDRAWAL", "没有可执行的备料步骤");
        return context.taskKernel().submitTask(new PreparationTask(ID, requests, ChestProtocol.opening(), maxAgeMs));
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
