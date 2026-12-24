package com.gtnhflow.feature.storage;

import java.util.Optional;
import java.util.UUID;

import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiProgress;
import com.gtnhflow.api.publicapi.perception.FluidWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.task.FlowPlugin;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.Withdrawal;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiPanelModel;
import com.gtnhflow.api.publicapi.ui.UiViewHandle;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.feature.storage.ui.StoragePage;

/** One player request at a time. No task can broaden an approved selection or grant access. */
public final class StoragePlugin implements FlowPlugin {

    private FlowPluginContext context;
    private Withdrawal task;
    private long requested;
    private ItemKey icon;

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

    public UiEntryKey installTerminal(StoragePage.Reader reader) {
        UiEntryKey key = new UiEntryKey(pluginId(), "terminal");
        context.uiSlotRegistry().register(new UiSlotRegistration(key, UiSlotKind.NAVIGATION, "仓库", 20,
            (kit, channel) -> new StoragePage(key, reader, this::submit, this::fill, this::lastDelivery,
                code -> context.diagnosticsSink().record(DiagnosticsEvent.builder(UUID.randomUUID().toString(),
                    pluginId(), DiagCategory.UI_ACTION, DiagSeverity.WARN).reasonCode(code).message("取物请求未执行").build()))));
        UiEntryKey progress = new UiEntryKey(pluginId(), "progress");
        context.uiSlotRegistry().register(new UiSlotRegistration(progress, UiSlotKind.STATUS_HUD, "任务", 20,
            (kit, channel) -> new UiViewHandle() {
                private UiPanelModel last;
                public UiEntryKey entryKey() { return progress; }
                public UiPanelModel panel() {
                    Optional<UiProgress> value = latest().map(current ->
                        new UiProgress(current.taskId(), icon, delivered(), requested, lastDelivery()));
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

    private String lastDelivery() {
        return latest().map(snapshot -> {
            String state;
            switch (snapshot.state()) {
                case SUCCEEDED: state = "已完成"; break;
                case CANCELLED: state = "已取消"; break;
                case PAUSED: state = "已暂停"; break;
                case RECONCILING: state = "待核对"; break;
                case FAILED: state = "已停止 · " + snapshot.terminalReasonCode().orElse("请查看日志"); break;
                default: state = "进行中";
            }
            return state + " · 已核对入包 " + delivered() + " " + unit();
        }).orElse("");
    }

    @Override
    public void onDisable() {
        context = null;
        task = null;
        icon = null;
        requested = 0;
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
        requested = selection.quantity();
        icon = selection.itemKey();
        return context.taskKernel().submitTask(task);
    }

    public TaskSnapshot fill(FluidWithdrawalRequest selection) {
        ready();
        task = context.withdrawals().fill(new TaskId("fill-" + UUID.randomUUID()), selection);
        requested = selection.amountMb();
        icon = null;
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
