package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.List;

import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.platform.ui.ConsoleModel.Page;

/** Frame compositor. Only rectangles and local action IDs survive a draw. */
public final class ConsoleRenderer {
    private final List<PanelWidgets.Target> targets = new ArrayList<>();

    public String hit(int x, int y) {
        for (PanelWidgets.Target target : targets) {
            if (target.bounds.contains(x, y)) return target.action;
        }
        return null;
    }

    public void draw(PanelCanvas canvas, ConsoleModel model, int width, int height, int mouseX, int mouseY) {
        targets.clear();
        ConsoleLayout layout = new ConsoleLayout(width, height, model.theme.spacingUnitPx());
        boolean modal = !model.confirm.isEmpty();
        PanelWidgets ui = new PanelWidgets(canvas, model.theme, targets, modal ? -1 : mouseX, modal ? -1 : mouseY);
        canvas.fill(0, 0, width, height, 0x99000000);
        ui.box(layout.frame, "shell", false);
        navigation(ui, model, layout);
        ConsolePages pages = new ConsolePages(ui, model);
        switch (model.page) {
            case OVERVIEW:
                int side = Math.max(94, layout.page.w / 3);
                new TopologyPanel(ui, model).draw(layout.page.before(side + layout.gap));
                pages.overview(layout.page.right(side), layout.gap);
                break;
            case MAP: new TopologyPanel(ui, model).draw(layout.page); break;
            case SETTINGS: pages.settings(layout.page); break;
            case DIAGNOSTICS: pages.diagnostics(layout.page); break;
            default: new ConsoleSelection(ui, model).draw(layout.page);
        }
        footer(ui, model, layout);
        if (modal) {
            targets.clear();
            ui = new PanelWidgets(canvas, model.theme, targets, mouseX, mouseY);
            PanelRect veil = layout.frame.below(layout.header.h + layout.gap);
            canvas.fill(veil.x, veil.y, veil.w, veil.h, 0xb0000000);
            ConsoleSelection.dialog(ui, model, veil);
        }
        header(ui, model, layout, modal);
    }

    private void header(PanelWidgets ui, ConsoleModel m, ConsoleLayout l, boolean modal) {
        ui.box(l.header, "panel", false);
        PanelRect bar = l.header.pad(4, 3);
        PanelIcon.FLOW.paint(ui, bar.left(bar.h));
        PanelRect brand = bar.after(bar.h + 4);
        ui.label(brand.left(28), "GTNH", "ink");
        ui.label(brand.after(28).left(27), "FLOW", "accent");
        ui.button(bar.right(19), "X", modal ? "back" : "close");
        PanelRect stop = bar.before(22).right(l.compact ? 50 : 78);
        ui.box(stop, ui.over(stop) ? "high" : "well", false);
        ui.border(stop, "bad");
        PanelIcon.STOP.paint(ui, stop.left(18));
        ui.center(stop.after(16), m.stopped ? "已急停" : l.compact ? "急停" : "急停 END", "bad");
        ui.target(stop, "stop");
        PanelRect check = bar.before(stop.w + 25).right(l.compact ? 57 : 81);
        ui.button(check, "待核对 " + m.restrictions.size(), modal ? null : "page:RESTRICTIONS",
            m.restrictions.isEmpty() ? "mid" : "warn");
        PanelRect status = brand.after(58).before(check.w + stop.w + 30);
        ui.fill(status.left(1), "edge");
        boolean healthy = m.health.canAcceptNewActions();
        String title = m.dimension == null ? "世界未连接" : "维度 " + m.dimension.value();
        if (!healthy) title = "诊断异常";
        else if (m.stopped) title = "已急停";
        else if (status.w > 134 && m.session != null) title += "    /    " + title(m.page);
        ui.fill(status.after(4).left(8).center(4, 4),
            m.stopped || !healthy ? "bad" : m.session == null ? "warn" : "ok");
        ui.label(status.after(15), title, healthy && !m.stopped ? "mid" : "bad");
    }

    static String title(Page page) {
        switch (page) {
            case OVERVIEW: return "总览";
            case MAP: return "地图";
            case TASKS: return "任务";
            case RESTRICTIONS: return "待核对";
            case DIAGNOSTICS: return "诊断";
            case SETTINGS: return "设置";
            default: return "插件";
        }
    }

    private void navigation(PanelWidgets ui, ConsoleModel m, ConsoleLayout layout) {
        PanelRect rail = layout.navigation;
        ui.box(rail, "well", true);
        PanelRect list = rail.pad(3);
        Page[] pages = Page.values();
        int nav = firstSlot(m, UiSlotKind.NAVIGATION);
        int rows = pages.length + (nav >= 0 && !layout.compact ? 1 : 0);
        list = list.top(rows * 38);
        for (int i = 0; i < pages.length; i++) {
            Page page = pages[i];
            PanelRect cell = list.row(i, rows, 2);
            boolean active = page == m.page;
            ui.box(cell, active || ui.over(cell) ? "high" : "panel", false);
            if (active) ui.fill(cell.left(2), "accent");
            PanelIcon.valueOf(page.name()).paint(ui, cell.left(layout.compact ? cell.w : 24).pad(1));
            if (!layout.compact) ui.label(cell.after(25), title(page), active ? "accent" : "mid");
            if (ui.over(cell)) ui.hint = title(page) + "    Tab 切页";
            ui.target(cell, "page:" + page.name());
        }
        if (rows > pages.length) ui.button(list.row(rows - 1, rows, 2), m.entries.get(nav).title, "entry:" + nav);
        PanelRect lower = rail.pad(5).below(list.h + 8);
        if (lower.h >= 12) {
            for (int i = 0; i < 3; i++) {
                PanelRect vent = lower.bottom(12).row(i, 3, 1);
                ui.fill(vent.top(1), "rim");
                ui.fill(vent.bottom(1), "grid");
            }
        }
    }

    static int firstSlot(ConsoleModel model, UiSlotKind kind) {
        for (int i = 0; i < model.entries.size(); i++) {
            if (model.entries.get(i).kind == kind) return i;
        }
        return -1;
    }

    private void footer(PanelWidgets ui, ConsoleModel m, ConsoleLayout layout) {
        ui.box(layout.footer, "panel", false);
        PanelRect bar = layout.footer.pad(3);
        PanelRect logs = bar.left(63);
        ui.box(logs, ui.over(logs) ? "high" : "tile", false);
        PanelIcon.LOGS.paint(ui, logs.left(19));
        ui.label(logs.after(20), "本地日志", "mid");
        ui.target(logs, "logs");
        bar = bar.after(logs.w + 3);
        if (m.stopped) {
            ui.button(bar.left(51), "复位急停", "reset", "warn");
            bar = bar.after(54);
        }
        int quick = firstSlot(m, UiSlotKind.QUICK_TOOLBAR);
        if (quick >= 0) {
            ui.button(bar.left(62), m.entries.get(quick).title, "entry:" + quick);
            bar = bar.after(65);
        }
        String help = "Tab 切页   Esc 关闭";
        if (bar.w > 285) {
            if (m.page == Page.MAP) help = "方向键选格   滚轮分层   Home 居中   " + help;
            else help = "R 待核对   END 急停   " + help;
        }
        String message = ui.hint.isEmpty() ? m.message : ui.hint;
        ui.right(bar.before(4), message.isEmpty() ? help : message, message.isEmpty() ? "dim" : "accent");
    }
}
