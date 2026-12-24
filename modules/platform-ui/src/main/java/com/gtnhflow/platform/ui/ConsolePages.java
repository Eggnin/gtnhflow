package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.platform.ui.ConsoleModel.Page;

/** Read-only instruments and settings. */
final class ConsolePages {
    private final PanelWidgets ui;
    private final ConsoleModel m;
    private final DiagnosticsHealthSnapshot health;

    ConsolePages(PanelWidgets ui, ConsoleModel model) {
        this.ui = ui;
        m = model;
        health = m.health;
    }

    private String healthLabel() {
        if (health.state() == DiagnosticsHealthState.WRITE_FAILED) return "写入失败";
        return health.canAcceptNewActions() ? "正常" : "高水位";
    }

    private String queue() { return health.queuedEvents() + " / " + health.queueCapacity(); }

    private void gauge(PanelRect bar) {
        ui.meter(bar, health.queuedEvents(), health.queueCapacity(), health.canAcceptNewActions() ? "ok" : "bad");
    }

    void overview(PanelRect area, int gap) {
        int hud = ConsoleRenderer.firstSlot(m, UiSlotKind.STATUS_HUD);
        if (hud >= 0) {
            ConsoleSlots.Entry entry = m.entries.get(hud);
            String value = entry.lines.isEmpty() ? entry.title : entry.title + "  " + entry.lines.get(0);
            ui.button(area.bottom(18), value, "entry:" + hud, "info");
            area = area.above(18 + gap);
        }
        int section = area.h / 3;
        PanelRect status = area.top(section);
        ui.box(status, "panel", false);
        PanelRect state = status.pad(5);
        String mode = m.stopped ? "已急停" : m.session == null ? "未连接"
            : !health.canAcceptNewActions() ? "受限" : "已连接";
        String tone = m.stopped || !health.canAcceptNewActions() ? "bad" : m.session == null ? "warn" : "ok";
        int row = Math.max(ui.line + 2, Math.min(23, state.h / 3));
        PanelRect label = state.top(row);
        ui.fill(label.left(2).pad(0, 2), tone);
        ui.label(label.after(5).before(38), "平台状态", "ink");
        ui.right(label.right(38), mode, tone);
        state = state.below(row);
        ui.fill(state.top(1), "edge");
        if (state.h >= row * 3) {
            ui.label(state.top(row), m.player == null ? "坐标未知" : "玩家  X " + m.player.x() + "  Z " + m.player.z(), "mid");
            state = state.below(row);
        }
        String coverage = new TopologyPanel(ui, m).coverage();
        if (state.h >= 2 * row) {
            ui.label(state.top(row), "所在高度  Y " + (m.player == null ? "?" : m.player.y()), "mid");
            state = state.below(row);
        }
        ui.label(state, coverage, "dim");

        PanelRect links = area.below(section + gap).above(section + gap);
        link(links.row(0, 2, 2), Page.TASKS, "任务队列", m.tasks.size(), "info");
        link(links.row(1, 2, 2), Page.RESTRICTIONS, "待核对", m.restrictions.size(), "warn");

        PanelRect instrument = area.bottom(section);
        ui.box(instrument, ui.over(instrument) ? "high" : "panel", false);
        ui.target(instrument, "page:DIAGNOSTICS");
        PanelRect inside = instrument.pad(5);
        ui.label(inside.top(row).before(39), "黑匣子", "ink");
        ui.right(inside.top(row).right(39), healthLabel(), health.canAcceptNewActions() ? "ok" : "bad");
        gauge(inside.below(row + 2).top(8));
        PanelRect counters = inside.below(row + 11);
        ui.label(counters.top(row), "队列 " + queue(), "mid");
        if (counters.h >= 2 * row) {
            ui.label(counters.below(row), "记录缺口  " + health.gappedEventsCount(),
                health.gappedEventsCount() > 0 ? "warn" : "dim");
        }
    }

    private void link(PanelRect r, Page page, String title, int count, String tone) {
        ui.box(r, ui.over(r) ? "high" : "tile", false);
        PanelIcon.valueOf(page.name()).paint(ui, r.left(21));
        ui.label(r.after(21).before(30), title, "mid");
        ui.right(r.right(28).before(6), Integer.toString(count), count == 0 ? "dim" : tone);
        ui.target(r, "page:" + page.name());
    }

    private PanelRect content(PanelRect panel, String title, String tag) {
        ui.box(panel, "panel", false);
        PanelRect inside = panel.pad(7);
        PanelRect heading = inside.top(Math.min(28, inside.h / 7));
        ui.fill(heading.left(2).pad(0, 3), "accent");
        ui.label(heading.after(7).left(100), title, "ink");
        ui.right(heading.after(112), tag, "dim");
        ui.fill(heading.bottom(1), "edge");
        return inside.below(heading.h + 4);
    }

    void diagnostics(PanelRect panel) {
        PanelRect body = content(panel, "本地黑匣子", "logs/gtnhflow/");
        int step = Math.min(31, body.h / 8);
        PanelRect line = body.top(step);
        ui.label(line.left(104), "异步写入  " + healthLabel(), health.canAcceptNewActions() ? "ok" : "bad");
        ui.right(line.after(108), "事件队列  " + queue(), "ink");
        gauge(body.below(step).top(10));
        PanelRect detail = body.below(step + 12);
        ui.label(detail.top(step), "缺失事件  " + health.gappedEventsCount(), health.gappedEventsCount() == 0 ? "mid" : "warn");
        ui.label(detail.below(step).top(step), health.lastErrorSummary().isEmpty()
            ? "暂无错误摘要" : health.lastErrorSummary(), health.lastErrorSummary().isEmpty() ? "dim" : "bad");
        ui.label(detail.below(step * 2).top(step), new TopologyPanel(ui, m).evidence() + "   当前 T " + m.tick, "mid");
        ui.label(detail.below(step * 3).top(step), "世界会话  world-sessions/     任务  sessions/", "mid");
        ui.label(detail.below(step * 4).top(step), "日志仅保存在本机，包含现场坐标。", "dim");
        ui.button(body.bottom(step + 2), "打开本地日志目录", "logs", "accent");
    }

    void settings(PanelRect panel) {
        PanelRect body = content(panel, "界面设置", "GTNH FLOW");
        PanelRect theme = body.row(0, 3, 4);
        String id = m.theme.themeId();
        ui.label(theme.left(110), "主题  " + ConsoleThemes.label(id), "ink");
        PanelRect palette = theme.after(110).before(94);
        String[] names = { "well", "tile", "edge", "accent", "ok", "bad" };
        for (int i = 0; i < names.length; i++) {
            ui.fill(palette.column(i, names.length, 1).pad(0, theme.h / 3), names[i]);
        }
        ui.button(theme.right(89).center(89, Math.min(theme.h, 25)),
            "切换 " + ConsoleThemes.label(ConsoleThemes.next(id).themeId()), "theme", "accent");
        PanelRect hud = body.row(1, 3, 4);
        ui.fill(hud.top(1), "edge");
        ui.label(hud.before(92), "HUD 任务与异常提示", "mid");
        ui.button(hud.right(89).center(89, Math.min(hud.h, 25)), m.hudEnabled ? "常驻显示" : "自动显示", "hud");
        PanelRect slots = body.row(2, 3, 4);
        ui.fill(slots.top(1), "edge");
        int index = ConsoleRenderer.firstSlot(m, UiSlotKind.SETTINGS);
        ui.label(slots.before(92), index < 0 ? "暂无插件设置" : "插件设置", "dim");
        ui.button(slots.right(89).center(89, Math.min(slots.h, 25)), index < 0 ? "查看插件" : m.entries.get(index).title,
            index < 0 ? "page:PLUGINS" : "entry:" + index);
    }
}
