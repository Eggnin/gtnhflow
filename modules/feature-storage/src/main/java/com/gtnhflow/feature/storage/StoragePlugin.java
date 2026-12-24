package com.gtnhflow.feature.storage;

import java.util.Optional;

import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.FlowPlugin;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.feature.storage.adapter.LocalChestProtocol;
import com.gtnhflow.feature.storage.core.WithdrawalTask;

/** One player request at a time. No task can broaden an approved selection or grant access. */
public final class StoragePlugin implements FlowPlugin {

    private FlowPluginContext context;
    private WithdrawalTask task;

    @Override public String pluginId() { return WithdrawalTask.PLUGIN; }
    @Override public String displayNameKey() { return "storage"; }
    @Override public void onEnable(FlowPluginContext context) { this.context = context; }
    @Override public void onDisable() { context = null; task = null; }

    public TaskSnapshot submit(StorageWithdrawalRequest selection) {
        if (context == null) throw new IllegalStateException("取物插件未启用");
        if (!context.taskKernel().activeTasks().isEmpty()) throw new IllegalStateException("已有取物任务，请先核对进度");
        if (!LocalChestProtocol.supports(selection.targetRef())
            || selection.stamp().telemetrySource() == TelemetrySource.CONTAINER_SYNC) {
            throw new IllegalArgumentException("请选择已授权铁箱的可见库存");
        }
        WorldPerception world = context.worldPerception();
        boolean eligible = world.windowWithdrawalCandidates(selection.itemKey(), selection.quantity(),
            WithdrawalTask.DISPLAY_AGE_MS).stream().anyMatch(candidate -> candidate.targetRef().equals(selection.targetRef())
                && candidate.stamp().equals(selection.stamp()));
        if (!eligible) throw new IllegalStateException("库存不足、已过期或未获授权，请重新查看箱子");
        task = new WithdrawalTask(selection, LocalChestProtocol.opening());
        return context.taskKernel().submitTask(task);
    }

    public Optional<TaskSnapshot> latest() {
        return context == null || task == null || !task.inSession(context.worldPerception().currentSessionId())
            ? Optional.empty() : context.taskKernel().taskSnapshot(task.taskId());
    }

    public long delivered() {
        return task == null ? 0 : task.delivered();
    }

    public Optional<String> rejectionReason(ActionRequest request) {
        if (context == null || task == null || !task.expects(request)
            || !LocalChestProtocol.supports(request.targetRef())) return Optional.of("STORAGE_UNSELECTED");
        switch (request.actionKind()) {
            case MOVE_TO_TARGET:
            case OPEN_CONTAINER:
            case CONTAINER_CLICK:
            case CLOSE_CONTAINER:
                return Optional.empty();
            default:
                return Optional.of("STORAGE_UNSUPPORTED");
        }
    }
}
