package com.gtnhflow.platform.ui;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;

/** One foreground lifetime. Paint callbacks close over exact immutable identities, never mutable list offsets. */
final class Desk {
    enum Page { ENTRY, TASKS, DEVICES, SETTINGS }
    enum Overlay { NONE, REVIEW, MORE, FACES, CONFIRM, MESSAGE }

    final UiHost host;
    final PlayerCommands player;
    final DeskInput input = new DeskInput();
    final FormEditor editor = new FormEditor();
    final SessionId session;
    private final ConcurrentLinkedQueue<String> feedback = new ConcurrentLinkedQueue<>();
    private boolean logsPending;
    private boolean disposed;
    boolean closing;
    PlayerTool picking;
    Page page = Page.TASKS;
    Overlay overlay = Overlay.NONE;
    UiSlotRegistration selected;
    List<UiSlotRegistration> navigation = Collections.emptyList();
    List<TaskSnapshot> tasks = Collections.emptyList();
    List<UnresolvedRestriction> restrictions = Collections.emptyList();
    List<TargetRef> targets = Collections.emptyList();
    DiagnosticsHealthSnapshot health;
    TaskId taskId;
    TargetRef target;
    int offset, reviewIndex, dialogPage;
    String dialogTitle = "", confirmLabel = "";
    List<String> dialogLines = Collections.emptyList();
    Runnable confirmation;
    String feedbackText = "";
    private long feedbackUntil;
    final DeskRenderer renderer = new DeskRenderer();

    Desk(UiHost host, PlayerCommands player) {
        this.host = host;
        this.player = player;
        session = host.model().session;
    }

    void open(boolean review, PlayerTool tool, TargetRef picked) {
        if (!valid()) return;
        sample();
        if (tool != null) {
            page(Page.DEVICES);
            if (picked == null) message("未选中目标", "请对准可用的方块，或手持已连接的终端。");
            else reviewTool(tool, picked);
        } else if (review || !restrictions.isEmpty()) {
            page(Page.TASKS);
            show(Overlay.REVIEW);
        } else if (!navigation.isEmpty() && tasks.isEmpty() && !host.stopped()) {
            entry(navigation.get(0));
        } else page(Page.TASKS);
        host.event("desk_open", "打开控制台", false);
    }

    boolean valid() { return !disposed && session != null && session.equals(host.model().session); }

    void close() {
        if (valid()) {
            host.event("desk_close", "关闭控制台", false);
            host.unmount();
            host.modal(false);
        }
        disposed = true;
        input.reset();
    }

    void sample() {
        tasks = player.tasks.get();
        UnresolvedRestriction previous = reviewIndex < restrictions.size() ? restrictions.get(reviewIndex) : null;
        restrictions = player.restrictions.get();
        reviewIndex = Math.min(reviewIndex, Math.max(0, restrictions.size() - 1));
        if (overlay == Overlay.REVIEW && (restrictions.isEmpty() || !restrictions.get(reviewIndex).equals(previous))) {
            dialogPage = 0;
        }
        navigation = host.registry().entries(UiSlotKind.NAVIGATION);
        targets = player.targets.get();
        health = host.health();
        if (selected != null && !registered(selected)) {
            selected = null;
            page(Page.TASKS);
            notice("入口已卸载", true);
        }
        if (host.stopped() && page == Page.ENTRY) page(Page.TASKS);
        if (tasks.stream().noneMatch(row -> row.taskId().equals(taskId))) {
            taskId = tasks.isEmpty() ? null : tasks.get(0).taskId();
        }
        if (!targets.contains(target)) target = targets.isEmpty() ? null : targets.get(0);
        String reply = feedback.poll();
        if (reply != null) {
            logsPending = false;
            notice(reply, reply.startsWith("打开失败"));
        } else if (!feedbackText.isEmpty() && host.nanos() - feedbackUntil >= 0) feedbackText = "";
    }

    boolean registered(UiSlotRegistration item) {
        for (UiSlotRegistration live : host.registry().entries(item.slotKind())) if (item == live) return true;
        return false;
    }

    String title(UiSlotRegistration entry) { return host.kit().i18n().translate(entry.titleKey()); }

    void entry(UiSlotRegistration item) {
        if (host.stopped() || !registered(item)) {
            notice("入口不可用，请检查急停和插件状态", true);
            return;
        }
        if (item != selected || host.model().entry == null) {
            editor.clear();
            host.modal(false);
            host.mount(item.key());
            selected = item;
        }
        page(Page.ENTRY);
    }

    void page(Page next) {
        page = next;
        offset = 0;
        show(Overlay.NONE);
        host.event("desk_page", "切换页面 · " + next.name(), false);
    }

    void show(Overlay next) {
        overlay = next;
        dialogPage = 0;
        if (next != Overlay.CONFIRM) confirmation = null;
        host.modal(next != Overlay.NONE || page != Page.ENTRY);
        input.reset();
        editor.blur();
    }

    void message(String title, String text) {
        dialogTitle = title;
        dialogLines = Collections.singletonList(text);
        show(Overlay.MESSAGE);
    }

    void confirm(String title, String label, Runnable action, String... text) {
        dialogTitle = title;
        dialogLines = Arrays.asList(text);
        confirmLabel = label;
        confirmation = action;
        show(Overlay.CONFIRM);
    }

    void accept() {
        if (!valid() || overlay != Overlay.CONFIRM || confirmation == null) return;
        Runnable action = confirmation;
        show(Overlay.NONE);
        action.run();
    }

    void pauseAll(boolean escape) {
        if (!valid()) return;
        if (escape) player.escape.run();
        else player.pauseAll.run();
        notice("已请求暂停全部任务，请在任务队列逐项恢复", false);
        host.event(escape ? "desk_escape" : "pause_all", "玩家暂停全部任务", false);
        if (escape) closing = true;
    }

    void taskAction(TaskSnapshot row, String command) {
        if (!player.tasks.get().contains(row)) {
            notice("任务状态已变化，请重新选择", true);
            return;
        }
        if ("pause".equals(command)) {
            player.pause.accept(row.taskId());
        } else if ("resume".equals(command)) {
            if (host.stopped() || !host.health().canAcceptNewActions()) {
                notice("请先检查急停或日志状态", true);
                return;
            }
            if (player.restrictions.get().stream().anyMatch(r -> r.taskId().equals(row.taskId()))) {
                show(Overlay.REVIEW);
                return;
            }
            if (row.state() != TaskState.PAUSED && row.state() != TaskState.RECONCILING) return;
            player.resume.accept(row.taskId());
            if (player.tasks.get().stream().anyMatch(t -> t.taskId().equals(row.taskId())
                && t.state() == TaskState.RUNNING)) notice("已恢复，关闭面板后继续", false);
            else notice("未能恢复，请查看任务状态与日志", true);
        } else if ("cancel".equals(command) && row.state() == TaskState.PAUSED) {
            player.cancel.accept(row.taskId());
        }
    }

    void clear(UnresolvedRestriction row) {
        if (!player.restrictions.get().contains(row)) {
            notice("现场记录已变化，未解除限制", true);
            return;
        }
        boolean done = player.clear.test(row.resourceKey());
        notice(done ? "已解除所选资源的限制，任务不会自动恢复" : "未解除限制，请重新核对", !done);
        // Leave the dialog after one item so a double click cannot clear the next resource.
        show(Overlay.NONE);
    }

    void resetStop() {
        boolean done = host.stopped() && player.reset.getAsBoolean();
        notice(done ? "已复位，旧任务不会自动恢复" : "复位失败，请检查当前状态", !done);
    }

    void choose(PlayerTool tool) {
        if (!host.tools().contains(tool) || host.stopped()) {
            notice("入口已失效", true);
            return;
        }
        if ("held".equals(tool.id)) {
            TargetRef held = tool.target().orElse(null);
            if (held == null) message("未找到终端", "请手持已连接的无线终端。");
            else reviewTool(tool, held);
        } else {
            picking = tool;
            closing = true;
        }
    }

    private void reviewTool(PlayerTool tool, TargetRef picked) {
        if (!host.tools().contains(tool) || !picked.sessionId().equals(session) || host.stopped()) {
            notice("目标或插件已失效", true);
            return;
        }
        confirm(tool.label, "确认授权", () -> {
            if (host.stopped() || !host.tools().contains(tool)) notice("授权入口已失效", true);
            else {
                String result = tool.confirm(picked);
                discardSelection();
                message("授权结果", result);
            }
        }, "维度 " + picked.dimensionId().value() + "   " + label(picked), tool.description);
    }

    void revoke(TargetRef ref) {
        if (!player.targets.get().contains(ref)) notice("目标已变化，请重新核对", true);
        else {
            player.revoke.accept(ref);
            discardSelection();
            notice("已撤销此入口的临时授权", false);
        }
    }

    private void discardSelection() {
        host.unmount();
        selected = null;
        editor.clear();
        host.modal(page != Page.ENTRY || overlay != Overlay.NONE);
    }

    static String label(TargetRef ref) {
        if ("held".equals(ref.endpointId().orElse(""))) return "手持无线终端";
        return ref.position() + ref.endpointId().map(id -> " · " + id).orElse("");
    }

    void logs() {
        if (logsPending) return;
        logsPending = true;
        LogDirectory.open(player.logs, host.logPath(), feedback::offer);
    }

    void notice(String value, boolean warning) {
        feedbackText = value;
        feedbackUntil = host.nanos() + 5_000_000_000L;
        host.event(warning ? "desk_refused" : "desk_feedback", value, warning);
    }

    void action(String action, PanelFrame drawn) {
        if (!valid() || action == null || drawn == null) return;
        if ("pauseAll".equals(action)) { pauseAll(false); return; }
        if (drawn.generation != host.model().generation || drawn.stopped != host.stopped()) {
            notice("画面已变化，请重新操作", true);
            return;
        }
        if (!action.startsWith("field:") && !"search".equals(action)) editor.blur();
        try {
            if (input.run(action)) {
                host.event("desk_control", "操作控件 · " + action, false);
            } else if (page == Page.ENTRY && overlay == Overlay.NONE && !host.stopped()) {
                host.dispatch(action, drawn);
            }
        } catch (RuntimeException | LinkageError failure) {
            host.reportFailure("DESK_INPUT_FAILED", failure);
            message("操作未完成", "请检查现场和本地日志。");
        }
    }
}
