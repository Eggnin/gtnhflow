package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;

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

    static String healthLabel(DiagnosticsHealthSnapshot health) {
        if (health.state() == DiagnosticsHealthState.WRITE_FAILED) return "写入失败";
        return health.canAcceptNewActions() ? "正常" : "高水位";
    }

    private String queue() { return health.queuedEvents() + " / " + health.queueCapacity(); }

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
        int step = Math.min(27, body.h / 8);
        PanelRect strip = body.top(step * 3);
        ui.box(strip, "screen", true);
        PanelRect inside = strip.pad(6, 3);
        ui.label(inside.left(103).top(step), "异步写入  " + healthLabel(health),
            health.canAcceptNewActions() ? "mint" : "gold");
        ui.right(inside.after(108).top(step), "事件队列  " + queue(), "white");
        ui.meter(inside.below(step).top(8), health.queuedEvents(), health.queueCapacity(),
            health.canAcceptNewActions() ? "mint" : "gold");
        ui.label(inside.bottom(step), "缺失事件  " + health.gappedEventsCount(),
            health.gappedEventsCount() == 0 ? "pale" : "gold");
        PanelRect detail = body.below(strip.h + 3);
        ui.label(detail.top(step), health.lastErrorSummary().isEmpty()
            ? "暂无错误摘要" : health.lastErrorSummary(), health.lastErrorSummary().isEmpty() ? "dim" : "bad");
        ui.label(detail.below(step).top(step), new TopologyPanel(ui, m).evidence() + "   当前 T " + m.tick, "mid");
        ui.label(detail.below(step * 2).top(step), "世界会话  world-sessions/     任务  sessions/", "mid");
        ui.label(detail.below(step * 3).top(step - 3), "日志仅保存在本机，包含现场坐标。", "dim");
        ui.button(body.bottom(step), "打开本地日志目录", "logs", "accent");
    }

    void settings(PanelRect panel) {
        PanelRect body = content(panel, "界面设置", "GTNH FLOW");
        PanelRect theme = body.row(0, 4, 4);
        String id = "alloy";
        for (int i = 0; i < 4; i++) {
            UiThemeTokens palette = ConsoleThemes.byId(id);
            PanelRect option = theme.column(i, 4, 3);
            boolean active = m.theme.themeId().equals(id);
            ui.box(option, ui.over(option) || active ? "high" : "tile", false);
            if (active) ui.border(option, "accent");
            PanelRect sample = option.pad(5, 4).above(13);
            String[] colors = {"panel", "well", "accent", "ok"};
            for (int c = 0; c < colors.length; c++) {
                ui.drawColor(sample.column(c, 4, 0), palette.colorOrDefault(colors[c], 0));
            }
            ui.center(option.bottom(16).above(2), ConsoleThemes.label(id), "ink");
            String action = ConsoleThemes.next(m.theme.themeId()).themeId().equals(id) ? "theme" : "palette:" + id;
            ui.target(option, action);
            id = ConsoleThemes.next(id).themeId();
        }
        PanelRect hud = body.row(1, 4, 4);
        ui.fill(hud.top(1), "edge");
        ui.label(hud.before(92), "HUD 任务与异常提示", "mid");
        ui.button(hud.right(89).center(89, Math.min(hud.h, 25)), m.hudEnabled ? "常驻显示" : "自动显示", "hud");
        PanelRect controls = body.row(2, 4, 4);
        ui.fill(controls.top(1), "edge");
        ui.label(controls.before(92), m.layout.locked ? "面板尺寸已锁定" : "拖动分隔条调整面板", "mid");
        ui.button(controls.right(89).center(89, Math.min(controls.h, 25)),
            m.layout.locked ? "解锁布局" : "恢复默认布局", m.layout.locked ? "lock" : "defaults");
        PanelRect slots = body.row(3, 4, 4);
        ui.fill(slots.top(1), "edge");
        int index = ConsoleRenderer.firstSlot(m, UiSlotKind.SETTINGS);
        ui.label(slots.before(92), index < 0 ? "暂无插件设置" : "插件设置", "dim");
        ui.button(slots.right(89).center(89, Math.min(slots.h, 25)), index < 0 ? "查看插件" : m.entries.get(index).title,
            index < 0 ? "page:PLUGINS" : "entry:" + index);
    }
}
