package com.gtnhflow.platform.ui;

import java.util.List;

import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.ui.ConsoleModel.Page;

/** Binds destructive operations to the reviewed frame and rechecks the kernel before committing. */
final class ConsoleSafety {
    private final TaskKernel kernel;
    private final ConsoleModel.State state;
    private ConsoleModel pending;
    private long confirmStart;

    ConsoleSafety(TaskKernel kernel, ConsoleModel.State state) {
        this.kernel = kernel;
        this.state = state;
    }

    boolean expired(long now) {
        return pending != null && !validPending(now);
    }

    boolean apply(String id, long now, ConsoleModel drawn) {
        switch (id) {
            case "confirm": return confirm(now, drawn);
            case "reset":
                if (!drawn.stopped || !kernel.isEmergencyStopped()) return false;
                return arm(id, now, drawn);
            case "clear":
                if (!currentRestriction(drawn)) return false;
                return arm(id, now, drawn);
            case "pause": case "resume": case "cancel":
                if (!currentTask(drawn)) return false;
                TaskSnapshot task = drawn.tasks.get(state.index);
                if ("cancel".equals(id)) return task.state() == TaskState.PAUSED && arm(id, now, drawn);
                if ("pause".equals(id)) {
                    if (task.state() == TaskState.PAUSED) return false;
                    kernel.pauseTask(task.taskId(), "玩家在控制台暂停");
                    state.message = "已提交暂停请求";
                } else {
                    if (kernel.isEmergencyStopped() || (task.state() != TaskState.PAUSED
                        && task.state() != TaskState.RECONCILING)) return false;
                    kernel.resumeTask(task.taskId());
                    TaskSnapshot updated = kernel.taskSnapshot(task.taskId()).orElse(null);
                    state.message = updated != null && updated.state() == TaskState.RUNNING
                        ? "已恢复，关闭面板后继续执行" : "恢复未生效，请先核对未决资源";
                }
                return true;
            default: return false;
        }
    }

    private boolean currentTask(ConsoleModel drawn) {
        if (drawn.page != Page.TASKS || drawn.index >= drawn.tasks.size() || drawn.session == null) return false;
        TaskSnapshot task = drawn.tasks.get(drawn.index);
        TaskSnapshot current = kernel.taskSnapshot(task.taskId()).orElse(null);
        return current != null && !current.state().isTerminal() && current.state() == task.state()
            && current.generation().equals(task.generation()) && current.taskId().equals(task.taskId())
            && state.index < state.tasks.size() && state.tasks.get(state.index).taskId().equals(task.taskId());
    }

    private boolean currentRestriction(ConsoleModel drawn) {
        if (drawn.page != Page.RESTRICTIONS || drawn.index >= drawn.restrictions.size()
            || drawn.session == null || drawn.dimension == null) return false;
        UnresolvedRestriction restriction = drawn.restrictions.get(drawn.index);
        List<UnresolvedRestriction> current = kernel.unresolvedRestrictions();
        return drawn.dimension.equals(restriction.dimensionId())
            && state.index < current.size() && restriction.equals(current.get(state.index));
    }

    private boolean arm(String id, long now, ConsoleModel drawn) {
        state.confirm = id;
        state.confirmVersion++;
        confirmStart = now;
        pending = drawn;
        return true;
    }

    void disarm() {
        state.confirm = "";
        pending = null;
    }

    private boolean validPending(long now) {
        if (pending == null || now - confirmStart < 0 || now - confirmStart >= 30_000_000_000L
            || pending.page != state.page || pending.index != state.index
            || pending.stopped != kernel.isEmergencyStopped()) return false;
        switch (state.confirm) {
            case "clear": return currentRestriction(pending);
            case "cancel": return currentTask(pending);
            case "reset": return pending.stopped;
            default: return false;
        }
    }

    private boolean confirm(long now, ConsoleModel drawn) {
        if (state.confirmVersion != drawn.confirmVersion || !validPending(now)) return false;
        String id = state.confirm;
        ConsoleModel target = pending;
        disarm();
        switch (id) {
            case "clear":
                if (!kernel.reconcileAndClearRestriction(target.restrictions.get(target.index).resourceKey(),
                    "玩家已在现场核对并明确解除")) return false;
                state.message = "已解除所选资源的限制";
                state.detailPage = 0;
                return true;
            case "cancel":
                kernel.cancelTask(target.tasks.get(target.index).taskId(), "玩家在控制台确认取消");
                state.message = "已提交取消请求";
                return true;
            case "reset":
                if (!kernel.resetEmergencyStop("玩家在控制台确认复位")) return false;
                state.message = "急停已复位，旧任务不会自动恢复";
                return true;
            default: return false;
        }
    }

}
