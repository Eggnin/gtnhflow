package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.List;

import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.platform.ui.DeskPaint.Mark;

/** The terminal owns navigation and safety controls. Only plugin declarations populate the work area. */
final class DeskRenderer {
    private static final class Tab {
        final String label, id;
        final boolean active;
        final Mark icon;
        final Runnable action;
        Tab(String label, String id, boolean active, Mark icon, Runnable action) {
            this.label = label;
            this.id = id;
            this.active = active;
            this.icon = icon;
            this.action = action;
        }
    }

    void draw(Desk d, PanelWidgets ui, PanelFrame frame, PanelLayout layout, int width, int height,
        List<PanelWidgets.Target> targets, PanelRenderer panels, PluginLayout content) {
        d.input.begin();
        List<Tab> tabs = tabs(d);
        int widthNeeded = 0;
        for (Tab tab : tabs) widthNeeded += Math.min(76, ui.canvas.width(tab.label) + 10);
        DeskLayout l = new DeskLayout(layout.frame, widthNeeded);
        ui.fill(new PanelRect(0, 0, width, height), "veil");
        DeskPaint.frame(ui, l.frame);
        navigation(d, ui, l, tabs);
        PanelRect pause = header(d, ui, l, frame);
        switch (d.page) {
            case ENTRY:
                if (frame.entry == null) DeskPaint.empty(ui, l.body, "此页面暂时不可用，请检查日志");
                else if (frame.entry.panel.workspace().isPresent()) WorkspaceView.draw(d, ui, l, frame, content);
                else if (frame.entry.panel.form().isPresent()) DeskForms.draw(d, ui, l, frame, content);
                else panels.details(ui.within(l.body), frame, l.body);
                break;
            case TASKS: DeskPages.tasks(d, ui, l, frame); break;
            case DEVICES: DeskPages.devices(d, ui, l, frame); break;
            case SETTINGS: DeskPages.settings(d, ui, l, frame); break;
        }
        footer(d, ui, l, frame);
        if (d.overlay != Desk.Overlay.NONE) {
            targets.clear();
            d.input.begin();
            ui.hint = "";
            ui.fill(l.frame, "scrim");
            DeskPaint.button(ui, pause, "全部暂停", "pauseAll", false, Mark.PAUSE);
            ui.border(pause, "warn");
            DeskDialogs.draw(d, ui, l);
        }
        d.input.finish(ui, targets);
        d.input.focusHint(ui);
    }

    private PanelRect header(Desk d, PanelWidgets ui, DeskLayout l, PanelFrame frame) {
        PanelRect bar = l.header;
        PanelRect close = bar.right(l.control);
        int w = Math.max(54, ui.canvas.width("全部暂停") + 19);
        PanelRect pause = bar.before(close.w + 2).right(w);
        PanelRect review = bar.before(close.w + pause.w + 4).right(31);
        DeskPaint.button(ui, review, frame.stopped ? "急停" : d.restrictions.isEmpty() ? "核对" :
            Integer.toString(d.restrictions.size()), d.input.bind("review", () -> {
                if (frame.stopped) d.page(Desk.Page.TASKS);
                else d.show(Desk.Overlay.REVIEW);
            }), false, Mark.ALERT);
        if (frame.stopped || !d.restrictions.isEmpty()) ui.border(review, "bad");
        DeskPaint.button(ui, pause, "全部暂停", "pauseAll", false, Mark.PAUSE);
        ui.border(pause, "warn");
        DeskPaint.button(ui, close, "", d.input.bind("close", () -> d.closing = true), false, Mark.CLOSE);
        if (ui.over(close)) ui.tooltip("返回游戏，保留任务状态");
        if (ui.over(pause)) ui.tooltip("暂停全部任务，需手动恢复");
        if (ui.over(review)) ui.tooltip(frame.stopped ? "系统急停，查看复位条件" : "待核对资源 " + d.restrictions.size());
        return pause;
    }

    private List<Tab> tabs(Desk d) {
        List<Tab> tabs = new ArrayList<>();
        for (int i = 0; i < Math.min(3, d.navigation.size()); i++) {
            UiSlotRegistration item = d.navigation.get(i);
            tabs.add(new Tab(d.title(item), "entry." + i, d.page == Desk.Page.ENTRY && item == d.selected,
                i == 0 && d.navigation.size() > 1 ? Mark.GRAPH : Mark.MODULE, () -> d.entry(item)));
        }
        String title = d.host.registry().entries(UiSlotKind.STATUS_HUD).stream()
            .filter(item -> d.navigation.stream().anyMatch(n -> n.key().pluginId().equals(item.key().pluginId())))
            .findFirst().map(d::title).orElse("任务");
        tabs.add(new Tab(title, "tasks", d.page == Desk.Page.TASKS, Mark.TASKS, () -> d.page(Desk.Page.TASKS)));
        if (!d.host.tools().isEmpty() || !d.targets.isEmpty()) {
            tabs.add(new Tab("设备", "devices", d.page == Desk.Page.DEVICES, Mark.DEVICE, () -> d.page(Desk.Page.DEVICES)));
        }
        if (!DeskDialogs.extras(d).isEmpty()) {
            tabs.add(new Tab("扩展", "more", d.page == Desk.Page.ENTRY && DeskDialogs.extras(d).contains(d.selected),
                Mark.MODULE, () -> d.show(Desk.Overlay.MORE)));
        }
        return tabs;
    }

    private void navigation(Desk d, PanelWidgets ui, DeskLayout l, List<Tab> tabs) {
        int spare = l.tabs.w;
        for (Tab tab : tabs) spare -= Math.min(76, ui.canvas.width(tab.label) + 10);
        int extra = PanelLayout.clamp(spare / tabs.size(), 0, 17);
        int x = 0;
        for (int i = 0; i < tabs.size(); i++) {
            Tab tab = tabs.get(i);
            int tw = ui.canvas.width(tab.label);
            PanelRect r = spare < 0 ? DeskLayout.column(l.tabs, i, tabs.size(), 1)
                : l.tabs.after(x).left(Math.min(76, tw + 10) + extra - 1);
            x += r.w + 1;
            if (tab.active || ui.over(r)) ui.fill(r, tab.active ? "panel" : "high");
            String tone = tab.active ? "accent" : "ink";
            if (tab.active) ui.fill(r.bottom(2), "accent");
            if (r.w >= tw + 16) {
                PanelRect text = r.center(tw + 13, r.h);
                tab.icon.paint(ui, text.left(9), tone);
                ui.label(text.after(13), tab.label, tone);
            } else ui.center(r.pad(1, 0), tab.label, tone);
            ui.target(r, d.input.bind(tab.id, tab.action));
        }
    }

    private void footer(Desk d, PanelWidgets ui, DeskLayout l, PanelFrame frame) {
        PanelRect bar = l.footer;
        int step = bar.h + 2;
        PanelRect tools = bar.right(step * 5);
        tool(ui, tools, step, 0, Mark.FOLDER, d.input.bind("logs", d::logs), "打开本地日志");
        tool(ui, tools, step, 1, frame.day ? Mark.MOON : Mark.SUN,
            d.input.bind("light", () -> d.host.appearance(!frame.day, frame.hud)), frame.day ? "切换黑色 · Ctrl + L" : "切换白色 · Ctrl + L");
        tool(ui, tools, step, 2, Mark.SLIDERS, d.input.bind("settings", () -> d.page(Desk.Page.SETTINGS)), "界面设置");
        tool(ui, tools, step, 3, Mark.EXPAND, frame.layout.locked ? null : d.input.bind("fill", () -> d.host.preference("fill")),
            frame.layout.locked ? "布局已锁定" : frame.layout.filled ? "恢复侧栏" : "铺满窗口");
        tool(ui, tools, step, 4, frame.layout.locked ? Mark.LOCK : Mark.OPEN,
            d.input.bind("lock", () -> d.host.preference("lock")), frame.layout.locked ? "解锁布局" : "锁定布局");
        int running = 0, queued = 0, paused = 0;
        for (com.gtnhflow.api.publicapi.task.TaskSnapshot task : d.tasks) {
            if (task.state() == TaskState.QUEUED) queued++;
            else if (task.state() == TaskState.PAUSED) paused++;
            else if (task.state() == TaskState.RUNNING || task.state() == TaskState.WAITING) running++;
        }
        String status = "运行中 " + running + "   排队 " + queued + (paused > 0 ? "   暂停 " + paused : "");
        boolean fault = frame.stopped || !d.health.canAcceptNewActions();
        if (!d.feedbackText.isEmpty()) status = d.feedbackText;
        if (!d.restrictions.isEmpty()) status = "待核对 " + d.restrictions.size() + "   " + status;
        if (fault) status = frame.stopped ? "系统急停" : "本地日志异常，停止接纳新动作";
        ui.fill(bar.left(12).center(5, 5), fault ? "bad" : d.restrictions.isEmpty() ? "ok" : "warn");
        ui.label(bar.before(tools.w + 3).after(14), status, fault ? "bad" : "ink");
    }

    private static void tool(PanelWidgets ui, PanelRect r, int step, int index, Mark icon, String action, String label) {
        PanelRect cell = r.after(step * index + 2).left(step - 2);
        DeskPaint.button(ui, cell, "", action, false, icon);
        if (ui.over(cell)) ui.tooltip(label);
    }
}
