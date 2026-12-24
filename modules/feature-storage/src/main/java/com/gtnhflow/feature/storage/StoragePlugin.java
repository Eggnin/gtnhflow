package com.gtnhflow.feature.storage;

import java.util.Optional;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.FluidWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.FlowPlugin;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.feature.storage.adapter.LocalChestProtocol;
import com.gtnhflow.feature.storage.core.BlockWithdrawalTask;
import com.gtnhflow.feature.storage.core.StorageTask;
import com.gtnhflow.feature.storage.core.TankWindowTask;
import com.gtnhflow.feature.storage.core.WithdrawalTask;

/** One player request at a time. No task can broaden an approved selection or grant access. */
public final class StoragePlugin implements FlowPlugin {

    private FlowPluginContext context;
    private StorageTask task;

    @Override
    public String pluginId() {
        return WithdrawalTask.PLUGIN;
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

    private WorldPerception ready() {
        if (context == null) throw new IllegalStateException("取物插件未启用");
        if (!context.taskKernel()
            .activeTasks()
            .isEmpty()) throw new IllegalStateException("已有取物任务，请先核对进度");
        return context.worldPerception();
    }

    public TaskSnapshot submit(StorageWithdrawalRequest selection) {
        WorldPerception world = ready();
        StoragePort port = world.storagePort(selection.targetRef())
            .orElseThrow(() -> new IllegalArgumentException("来源已变化或无法识别"));
        if (selection.stamp()
            .telemetrySource() == TelemetrySource.CONTAINER_SYNC) {
            throw new IllegalArgumentException("请先关闭当前窗口并重新选择");
        }
        boolean eligible = world
            .windowWithdrawalCandidates(selection.itemKey(), selection.quantity(), WithdrawalTask.DISPLAY_AGE_MS)
            .stream()
            .anyMatch(
                candidate -> candidate.targetRef()
                    .equals(selection.targetRef())
                    && candidate.stamp()
                        .equals(selection.stamp()));
        if (!eligible) throw new IllegalStateException("库存不足、已过期或未获授权，请重新查看箱子");
        switch (port.kind()) {
            case DRAWER:
            case AIMED_DRAWER:
            case BARREL:
                task = new BlockWithdrawalTask(
                    port,
                    LocalChestProtocol.blockAdapter(port.kind()),
                    selection,
                    null,
                    null);
                break;
            case TANK:
            case FLUID_DRAWER:
            case TANK_WINDOW:
                throw new IllegalArgumentException("储罐请按 mB 取液");
            default:
                task = new WithdrawalTask(selection, port, LocalChestProtocol.opening(port));
        }
        return context.taskKernel()
            .submitTask(task);
    }

    public TaskSnapshot fill(FluidWithdrawalRequest selection) {
        WorldPerception world = ready();
        StoragePort port = world.storagePort(selection.targetRef())
            .orElseThrow(() -> new IllegalArgumentException("储罐已变化或无法识别"));
        if (!world.evaluateSpatialAccess(selection.targetRef(), AccessCapability.EXTRACT)
            .allowed()
            || !world.latestInventory(selection.targetRef(), TelemetrySource.CLIENT_WORLD)
                .filter(
                    i -> i.stamp()
                        .equals(selection.stamp()))
                .isPresent()) {
            throw new IllegalArgumentException("储罐库存或授权已变化");
        }
        CarrierFill carrier = world.carrierAt(selection.fluidKey(), selection.carrierSlot())
            .orElseThrow(() -> new IllegalArgumentException("请手持匹配的空流体单元或取水用空桶"));
        if (selection.amountMb() % carrier.amountMb() != 0
            || selection.amountMb() / carrier.amountMb() > carrier.count()) {
            throw new IllegalArgumentException("请按每个空容器 1000 mB 的准确容量选择数量");
        }
        boolean terminal = port.kind() == StoragePort.Kind.TERMINAL || port.kind() == StoragePort.Kind.HANDHELD;
        if (!terminal && !world.selectedCarrier(selection.fluidKey())
            .filter(c -> c.slot() == carrier.slot())
            .isPresent()) {
            throw new IllegalArgumentException("从储罐取液时，请手持指定的空容器");
        }
        if (terminal) {
            if (selection.carrierSlot() < 0 || carrier.count() != 1 || selection.amountMb() != 1000) {
                throw new IllegalArgumentException("终端取液请在末尾指定快捷栏位置，该格只放一个空容器，每次 1000 mB");
            }
            task = new TankWindowTask(selection, carrier, port, LocalChestProtocol.opening(port));
        } else if (port.kind() == StoragePort.Kind.TANK_WINDOW) {
            task = new TankWindowTask(selection, carrier, port, LocalChestProtocol.opening(port));
        } else if (port.kind() == StoragePort.Kind.TANK || port.kind() == StoragePort.Kind.FLUID_DRAWER) {
            if (port.kind() == StoragePort.Kind.FLUID_DRAWER && carrier.count() != 1) {
                throw new IllegalArgumentException("流体抽屉会处理整叠，请手持单个空容器");
            }
            task = new BlockWithdrawalTask(
                port,
                LocalChestProtocol.blockAdapter(port.kind()),
                null,
                selection,
                carrier);
        } else {
            throw new IllegalArgumentException("此入口没有核实过的直接取液协议");
        }
        return context.taskKernel()
            .submitTask(task);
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
