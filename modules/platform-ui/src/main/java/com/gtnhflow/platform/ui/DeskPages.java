package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;

import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;

/** Object homes owned by the host. No plugin IDs, commands or item semantics are interpreted here. */
final class DeskPages {
    private DeskPages() {}

    static String state(TaskState state) {
        switch (state) {
            case QUEUED: return "排队中";
            case RUNNING: return "执行中";
            case WAITING: return "等待中";
            case PAUSED: return "已暂停";
            case RECONCILING: return "待核对";
            case CANCELLED: return "已取消";
            case SUCCEEDED: return "已完成";
            default: return "已停止";
        }
    }

    static void tasks(Desk d, PanelWidgets ui, DeskLayout l, PanelFrame frame) {
        list(d, ui, l, "当前任务", d.tasks.size(), "当前没有任务", (index, lane) -> {
            TaskSnapshot task = d.tasks.get(index);
            boolean current = task.taskId().equals(d.taskId);
            row(ui, lane, task.summary(), state(task.state()), current,
                d.input.bind("task." + index, () -> { d.taskId = task.taskId(); d.dialogPage = 0; }));
        });
        PanelRect r = detail(ui, l, frame.stopped ? "系统急停" : "任务详情");
        if (frame.stopped) {
            DeskPaint.button(ui, r.bottom(l.control), "检查后复位",
                d.input.bind("reset", () -> d.confirm("复位系统急停", "确认复位", d::resetStop,
                    "确认已检查现场。复位不会恢复旧任务，也不会解除待核对资源。")), true);
            DeskForms.paragraphs(ui, r.above(l.control + 4), Arrays.asList("系统已停止派发。",
                "请先检查设备、背包和临时持物。"), d.input, "stop", 0, p -> {});
            return;
        }
        TaskSnapshot task = d.tasks.stream().filter(row -> row.taskId().equals(d.taskId)).findFirst().orElse(null);
        if (task == null) {
            List<String> text = new ArrayList<>();
            text.add("任务队列为空");
            text.add(d.navigation.isEmpty() ? "当前没有启用功能插件。" : "在终端提交后，可在这里跟踪进度。");
            text.add("按 Esc 暂停全部任务，松开不会自动恢复。");
            if (!d.health.canAcceptNewActions()) text.add("本地日志异常，暂停接纳新动作。");
            DeskForms.paragraphs(ui, r, text, d.input, "tasks.empty", d.dialogPage, p -> d.dialogPage = p);
            return;
        }
        boolean paused = task.state() == TaskState.PAUSED;
        boolean pending = d.restrictions.stream().anyMatch(row -> row.taskId().equals(task.taskId()));
        PanelRect buttons = r.bottom(l.control);
        if (paused) {
            DeskPaint.button(ui, DeskLayout.column(buttons, 0, 2, 3), "取消任务", d.input.bind("cancel",
                () -> d.confirm("取消已暂停任务", "确认取消", () -> d.taskAction(task, "cancel"),
                    task.summary(), "已确认的操作不会回滚，待核对资源仍会保留。")), false);
            buttons = DeskLayout.column(buttons, 1, 2, 3);
        }
        if (pending) {
            DeskPaint.button(ui, buttons, "核对资源", d.input.bind("task.review", () -> d.show(Desk.Overlay.REVIEW)), true);
        } else if (paused || task.state() == TaskState.RECONCILING) {
            DeskPaint.button(ui, buttons, "恢复任务", d.input.bind("resume", () -> d.taskAction(task, "resume")), true);
        } else {
            DeskPaint.button(ui, buttons, "暂停此项", d.input.bind("pause", () -> d.taskAction(task, "pause")), true);
        }
        List<String> lines = new ArrayList<>();
        lines.add(state(task.state()) + " · " + task.summary());
        String progress = d.host.progress(task).map(p -> p.text).orElse("");
        if (!progress.isEmpty()) lines.add(progress);
        if (pending) lines.add("有未核对的操作，请检查现场。");
        else if (paused) lines.add("需手动恢复，恢复前请检查临时持物。");
        else lines.add("关闭控制台后继续派发。");
        DeskForms.paragraphs(ui, r.above(l.control + 4), lines, d.input, "task.text", d.dialogPage, p -> d.dialogPage = p);
    }

    static void devices(Desk d, PanelWidgets ui, DeskLayout l, PanelFrame frame) {
        list(d, ui, l, "本次授权", d.targets.size(), "尚未连接设备或容器", (index, lane) -> {
            TargetRef ref = d.targets.get(index);
            String scope = d.player.window.test(ref) ? "设备" : d.player.transfer.test(ref) ? "仓储" : "查看";
            row(ui, lane, Desk.label(ref), scope, ref.equals(d.target),
                d.input.bind("target." + index, () -> { d.target = ref; d.dialogPage = 0; }));
        });
        PanelRect r = detail(ui, l, "设备与容器");
        List<PlayerTool> tools = d.host.tools();
        List<PlayerTool> common = new ArrayList<>();
        for (PlayerTool tool : tools) if (!tool.id.startsWith("face.")) common.add(tool);
        boolean faces = common.size() != tools.size();
        int count = common.size() + (faces ? 1 : 0);
        int columns = r.w >= 126 ? 2 : 1;
        int rows = (count + columns - 1) / columns;
        int height = l.control + 3;
        for (int i = 0; i < count; i++) {
            int start = i / columns * columns;
            PanelRect button = DeskLayout.column(r.below(i / columns * height).top(l.control), i % columns,
                Math.min(columns, count - start), 3);
            PlayerTool tool = i == common.size() ? null : common.get(i);
            String key = tool == null ? "faces" : "tool." + tool.id;
            DeskPaint.button(ui, button, tool == null ? "连接盖板" : tool.label,
                frame.stopped ? null : d.input.bind(key, () -> {
                    if (tool == null) d.show(Desk.Overlay.FACES);
                    else d.choose(tool);
                }), i == 0);
        }
        r = r.below(rows * height);
        List<String> lines = new ArrayList<>();
        TargetRef current = d.target;
        if (current != null) {
            lines.add("维度 " + current.dimensionId().value() + "  " + Desk.label(current));
            lines.add("实例 " + current.instanceVersion() + " · " + (d.player.window.test(current) ? "允许窗口取放 "
                : "") + (d.player.transfer.test(current) ? "允许提取" : "允许查看"));
            lines.add("仅限本次会话，仍须通过区域规则。");
            DeskPaint.button(ui, r.bottom(l.control), "撤销此处授权", d.input.bind("revoke",
                () -> d.confirm("撤销临时授权", "确认撤销", () -> d.revoke(current), Desk.label(current),
                    "撤销此实例的查看及操作权限。原有区域规则保持不变。")), false);
            r = r.above(l.control + 3);
        } else if (count == 0) lines.add("当前没有启用设备入口。");
        else {
            lines.add("先选连接类型，再回到世界对准目标。");
            lines.add("按 Enter 选取，返回这里核对坐标和权限。");
            lines.add("手持终端直接核对。授权仅在本次会话有效。");
        }
        DeskForms.paragraphs(ui, r, lines, d.input, "device.text", d.dialogPage, p -> d.dialogPage = p);
    }

    private static void list(Desk d, PanelWidgets ui, DeskLayout l, String title, int count, String empty,
        BiConsumer<Integer, PanelRect> draw) {
        DeskPaint.pane(ui, l.list);
        PanelRect area = l.list.pad(1);
        DeskPaint.heading(ui, area.top(l.control), title, Integer.toString(count));
        PanelRect rows = area.below(l.control + 2).pad(2);
        if (count == 0) {
            DeskPaint.empty(ui, rows, empty);
            return;
        }
        int step = l.shortScreen ? 25 : 29;
        if (count > rows.h / step) rows = rows.above(l.control + 3);
        int per = Math.max(1, rows.h / step);
        int pages = 1 + (count - 1) / per;
        int page = Math.min(pages - 1, d.offset / per);
        int first = page * per;
        for (int i = first; i < Math.min(first + per, count); i++) {
            draw.accept(i, rows.below((i - first) * step).top(step - 1));
        }
        if (pages > 1) {
            DeskPaint.pager(ui, area.bottom(l.control), page, pages, d.input, "rows", p -> d.offset = p * per);
            d.input.wheel(area, delta -> d.offset = PanelLayout.clamp(page + delta, 0, pages - 1) * per);
        }
    }

    private static void row(PanelWidgets ui, PanelRect lane, String title, String detail, boolean active, String id) {
        ui.fill(lane, active || ui.over(lane) ? "high" : "well");
        if (active) ui.fill(lane.left(2), "accent");
        PanelRect inner = lane.pad(5, 0);
        if (inner.w < 150 && inner.h >= ui.line * 2) {
            ui.label(inner.top(inner.h / 2), title, "ink");
            ui.label(inner.bottom(inner.h / 2), detail, "accent");
        } else {
            int w = ui.canvas.width(detail) + 3;
            ui.label(inner.before(w), title, "ink");
            ui.right(inner.right(w), detail, "accent");
        }
        ui.target(lane, id);
    }

    private static PanelRect detail(PanelWidgets ui, DeskLayout l, String title) {
        DeskPaint.pane(ui, l.detail);
        DeskPaint.heading(ui, l.detail.pad(1).top(l.control), title, "");
        return l.detail.pad(1).below(l.control).pad(l.gap + 2, l.gap + 1);
    }

    static void settings(Desk d, PanelWidgets ui, DeskLayout l, PanelFrame frame) {
        DeskPaint.pane(ui, l.list);
        DeskPaint.heading(ui, l.list.pad(1).top(l.control), "终端外观", "");
        PanelRect choices = l.list.pad(5).below(l.control + 2);
        int h = Math.min(64, (choices.h - 4) / 2);
        for (int i = 0; i < 2; i++) {
            boolean day = i == 0;
            boolean active = day == frame.day;
            PanelRect r = choices.below(i * (h + 4)).top(h);
            PanelWidgets sample = new PanelWidgets(ui.canvas, ConsoleThemes.terminal(day),
                new ArrayList<>(), -1, -1);
            DeskPaint.frame(sample, r);
            PanelRect slots = r.pad(6).left(36);
            DeskPaint.slot(sample, slots.left(18).center(18, 18));
            DeskPaint.slot(sample, slots.right(18).center(18, 18));
            sample.label(r.after(47).before(14), day ? "白色" : "黑色", "ink");
            if (active) DeskPaint.Mark.CHECK.paint(sample, r.before(4).right(12), "ink");
            if (active || ui.over(r)) ui.border(r, "accent");
            ui.target(r, d.input.bind(day ? "day" : "night", () -> d.host.appearance(day, frame.hud)));
        }
        PanelRect r = detail(ui, l, "显示设置");
        int step = l.control + 4;
        DeskPaint.button(ui, r.top(l.control), frame.hud ? "任务 HUD · 已开" : "任务 HUD · 已关",
            d.input.bind("hud", () -> d.host.appearance(frame.day, !frame.hud)), false);
        DeskPaint.button(ui, r.below(step).top(l.control), frame.layout.filled ? "显示两侧物品栏" : "铺满窗口",
            frame.layout.locked ? null : d.input.bind("window.fill", () -> d.host.preference("fill")), false);
        DeskPaint.button(ui, r.below(step * 2).top(l.control), frame.layout.locked ? "解锁布局" : "锁定布局",
            d.input.bind("window.lock", () -> d.host.preference("lock")), false);
        DeskPaint.button(ui, r.below(step * 3).top(l.control), "还原窗口布局",
            frame.layout.locked ? null : d.input.bind("defaults", () -> d.host.preference("defaults")), false);
        List<String> hints = new ArrayList<>();
        if (!d.host.displayWarning().isEmpty()) hints.add(d.host.displayWarning());
        hints.add("Ctrl + L 切换黑白外观");
        hints.add("Tab 切换焦点，Enter 确认");
        hints.add("Esc 暂停全部。点右上角关闭可返回游戏继续。");
        DeskForms.paragraphs(ui, r.below(step * 4), hints, d.input, "settings.text", d.dialogPage, p -> d.dialogPage = p);
    }
}
