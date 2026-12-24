package com.gtnhflow.platform.ui;

import java.io.File;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;

/** Player-only controls. No general task submission, physical execution or grant endpoint goes to a view. */
public final class PlayerCommands {
    final Supplier<List<TaskSnapshot>> tasks;
    final Supplier<List<UnresolvedRestriction>> restrictions;
    final Runnable pauseAll, escape;
    final Consumer<TaskId> pause, resume, cancel;
    final Predicate<ResourceKey> clear;
    final BooleanSupplier reset;
    final Supplier<List<TargetRef>> targets;
    final Predicate<TargetRef> window, transfer;
    final Consumer<TargetRef> revoke;
    final File logs;

    public PlayerCommands(TaskKernel kernel, Runnable pauseAll, Runnable escape, Supplier<List<TargetRef>> targets,
        Predicate<TargetRef> window, Predicate<TargetRef> transfer, Consumer<TargetRef> revoke, File logs) {
        this.pauseAll = pauseAll;
        this.escape = escape;
        this.targets = targets;
        this.window = window;
        this.transfer = transfer;
        this.revoke = revoke;
        this.logs = logs;
        tasks = kernel::activeTasks;
        restrictions = kernel::unresolvedRestrictions;
        pause = id -> kernel.pauseTask(id, "玩家暂停此任务");
        resume = kernel::resumeTask;
        cancel = id -> kernel.cancelTask(id, "PLAYER_CANCELLED");
        clear = key -> kernel.reconcileAndClearRestriction(key, "玩家已逐项核对现场并确认解除");
        reset = () -> kernel.resetEmergencyStop("玩家已检查现场并确认复位");
    }
}
