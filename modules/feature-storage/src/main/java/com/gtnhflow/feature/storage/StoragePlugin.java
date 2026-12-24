package com.gtnhflow.feature.storage;

import java.util.Optional;
import java.util.UUID;

import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.perception.FluidWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.task.FlowPlugin;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.Withdrawal;

/** One player request at a time. No task can broaden an approved selection or grant access. */
public final class StoragePlugin implements FlowPlugin {

    private FlowPluginContext context;
    private Withdrawal task;

    @Override
    public String pluginId() {
        return "storage";
    }

    @Override
    public String displayNameKey() {
        return "storage";
    }

    @Override
    public void onEnable(FlowPluginContext context) {
        this.context = context;
    }

    @Override
    public void onDisable() {
        context = null;
        task = null;
    }

    private void ready() {
        if (context == null) throw new IllegalStateException("取物插件未启用");
        if (!context.taskKernel()
            .activeTasks()
            .isEmpty()) throw new IllegalStateException("已有取物任务，请先核对进度");
    }

    public TaskSnapshot submit(StorageWithdrawalRequest selection) {
        ready();
        task = context.withdrawals().take(new TaskId("take-" + UUID.randomUUID()), selection);
        return context.taskKernel().submitTask(task);
    }

    public TaskSnapshot fill(FluidWithdrawalRequest selection) {
        ready();
        task = context.withdrawals().fill(new TaskId("fill-" + UUID.randomUUID()), selection);
        return context.taskKernel().submitTask(task);
    }

    public String unit() {
        return task == null ? "个" : task.unit();
    }

    public Optional<TaskSnapshot> latest() {
        return context == null || task == null
            || !task.inSession(
                context.worldPerception()
                    .currentSessionId()) ? Optional.empty()
                        : context.taskKernel()
                            .taskSnapshot(task.taskId());
    }

    public long delivered() {
        return task == null ? 0 : task.delivered();
    }

    public Optional<String> rejectionReason(ActionRequest request) {
        if (context == null || task == null || !task.expects(request)) return Optional.of("STORAGE_UNSELECTED");
        switch (request.actionKind()) {
            case MOVE_TO_TARGET:
            case LOOK_AT_TARGET:
            case OPEN_CONTAINER:
            case CONTAINER_CLICK:
            case ATOMIC_TRANSFER:
            case CLOSE_CONTAINER:
                return Optional.empty();
            default:
                return Optional.of("STORAGE_UNSUPPORTED");
        }
    }
}
