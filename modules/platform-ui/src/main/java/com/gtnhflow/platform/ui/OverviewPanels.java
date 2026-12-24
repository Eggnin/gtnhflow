package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;

/** Overview composed exclusively from the supplied session snapshot. */
final class OverviewPanels {
    private final PanelWidgets ui;
    private final ConsoleModel m;
    private final ConsoleLayout l;

    OverviewPanels(PanelWidgets ui, ConsoleModel model, ConsoleLayout layout) {
        this.ui = ui;
        m = model;
        l = layout;
    }

    void draw() {
        if (!l.compact) {
            new StoragePanel(ui, m).summary(l.left);
            tasks(l.bottom);
        }
        new TaskLinks(ui, m).draw(l.middle);
        details(l.right);
    }

    private void tasks(PanelRect area) {
        PanelRect title = area.top(18);
        ui.label(title, "任务队列", "ink");
        ui.right(title.after(42), m.tasks.size() + "  >", "accent");
        ui.target(title, "page:TASKS");
        PanelRect rows = area.below(20);
        if (m.tasks.isEmpty()) {
            ui.box(rows, "well", true);
            ui.center(rows, "暂无活动任务", "dim");
            return;
        }
        int step = rows.h < 66 ? 21 : 32;
        for (int i = 0; i < Math.min(m.tasks.size(), rows.h / step); i++) {
            TaskSnapshot task = m.tasks.get(i);
            PanelRect item = rows.below(i * step).top(step - 2);
            ui.box(item, ui.over(item) ? "high" : "tile", true);
            PanelIcon.TASKS.paint(ui, item.left(21).pad(2));
            PanelRect text = item.after(23).before(4);
            ui.label(text.top(step == 21 ? 19 : 15), task.taskId().value(), "ink");
            if (step > 21) ui.label(text.below(15), ConsoleSelection.state(task.state()), "accent");
            ui.target(item, "task:" + i);
            if (ui.over(item)) ui.hint = task.summary();
        }
    }

    private void details(PanelRect area) {
        boolean tight = area.h < 246;
        int row = tight ? 14 : 18;
        boolean fault = !m.health.canAcceptNewActions();
        String mode = m.stopped ? "已急停" : fault ? "受限" : m.session == null ? "未连接" : "已连接";
        ui.label(area.top(row), "世界状态", "ink");
        ui.right(area.top(row).after(42), mode, m.stopped || fault ? "bad" : m.session == null ? "dim" : "ok");
        ui.label(area.below(row).top(row), "维度 " + (m.dimension == null ? "?" : m.dimension.value())
            + (m.player == null ? "" : "   Y " + m.player.y()), "mid");
        int used = 2 * row;
        if (!tight) {
            // Preserve the existing nearby-target shortcut for clients using the original command ID.
            ui.button(area.below(used).top(row), ConsoleTab.DEVICES.title + "  >", "page:MAP");
            used += row + 3;
        }
        int hud = ConsoleRenderer.firstSlot(m, UiSlotKind.STATUS_HUD);
        if (hud >= 0) {
            ConsoleSlots.Entry entry = m.entries.get(hud);
            String value = entry.title + (entry.lines.isEmpty() ? "" : "  " + entry.lines.get(0));
            ui.button(area.below(used).top(17), value, "entry:" + hud);
            used += 19;
        }
        if (l.compact) {
            PanelRect task = area.below(used + 1).top(18);
            ui.box(task, ui.over(task) ? "high" : "tile", false);
            ui.label(task.after(5), "任务队列", "ink");
            ui.right(task.right(31).before(5), Integer.toString(m.tasks.size()), "accent");
            ui.target(task, "page:TASKS");
            used += 21;
        }
        int instrument = tight ? 53 : 65;
        PanelRect evidence = area.below(used + 2).above(instrument + 3);
        if (evidence.h > 75 && !m.tasks.isEmpty()) {
            TaskSnapshot task = m.tasks.get(0);
            PanelRect card = evidence.top(42);
            ui.box(card, ui.over(card) ? "high" : "well", true);
            ui.label(card.pad(4).top(16), task.taskId().value(), "ink");
            ui.label(card.pad(4).bottom(16), task.summary().isEmpty()
                ? ConsoleSelection.state(task.state()) : task.summary(), "accent");
            ui.target(card, "task:0");
            evidence = evidence.below(46);
        }
        PanelRect header = evidence.top(19);
        ui.button(header, "待核对 " + m.restrictions.size(), "page:RESTRICTIONS",
            m.restrictions.isEmpty() ? "mid" : "warn");
        PanelRect list = evidence.below(21);
        if (m.restrictions.isEmpty()) {
            ui.center(list.top(24), "暂无未决限制", "dim");
        }
        for (int i = 0; i < Math.min(list.h / 20, m.restrictions.size()); i++) {
            UnresolvedRestriction item = m.restrictions.get(i);
            PanelRect entry = list.below(i * 20).top(19);
            if (ui.over(entry)) ui.fill(entry, "high");
            PanelIcon.RESTRICTIONS.paint(ui, entry.left(17).pad(1));
            String reason = item.reasonCode();
            if (reason.equals("SYNC_TIMEOUT")) reason = "同步超时";
            if (reason.equals("MUTATION_UNRESOLVED")) reason = "变化待确认";
            ui.label(entry.after(19), reason, "warn");
            ui.target(entry, "review:" + i);
            if (ui.over(entry)) ui.hint = item.location().toString();
        }
        PanelRect health = area.bottom(instrument);
        if (ui.over(health)) ui.fill(health, "high");
        ui.rule(health);
        ui.label(health.below(2).top(row), "黑匣子", "ink");
        ui.right(health.below(2).top(row).after(36), ConsolePages.healthLabel(m.health), fault ? "bad" : "ok");
        ui.meter(health.below(row + 3).top(7), m.health.queuedEvents(), m.health.queueCapacity(), fault ? "bad" : "ok");
        ui.label(health.below(row + 11).top(row), "队列 " + m.health.queuedEvents() + " / " + m.health.queueCapacity(), "mid");
        ui.label(health.bottom(12), "缺口  " + m.health.gappedEventsCount(), m.health.gappedEventsCount() > 0 ? "warn" : "dim");
        ui.target(health, "page:DIAGNOSTICS");
    }
}
