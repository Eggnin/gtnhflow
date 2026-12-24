package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;

/** A read-only projection of real ownership. Missing or unrelated parents never acquire an edge. */
final class TaskLinks {
    private final PanelWidgets ui;
    private final ConsoleModel model;

    TaskLinks(PanelWidgets ui, ConsoleModel model) {
        this.ui = ui;
        this.model = model;
    }

    void draw(PanelRect panel) {
        ui.box(panel, "screen", true);
        PanelRect field = panel.pad(5);
        PanelRect head = field.top(20);
        int nav = ConsoleRenderer.firstSlot(model, UiSlotKind.NAVIGATION);
        if (nav >= 0) {
            ui.button(head.before(58), model.entries.get(nav).title, "entry:" + nav, "accent");
        } else {
            PanelIcon.PRESS.paint(ui, head.left(20));
            ui.label(head.after(24).before(58), ConsoleTab.WORKBENCH.title, "white");
        }
        ui.button(head.right(55), "队列  " + model.tasks.size(), "page:TASKS");
        ui.fill(field.below(22).top(1), "mesh");
        PanelRect body = field.below(24).above(19);
        for (int x = 3; x < body.w; x += 10) {
            for (int y = 3; y < body.h; y += 10) ui.fill(body.after(x).below(y).left(1).top(1), "mesh");
        }
        int count = Math.min(model.tasks.size(), Math.max(1, body.w / 80));
        if (count == 0) {
            PanelIcon.PRESS.paint(ui, body.center(30, 30));
            ui.center(body.bottom(body.h / 2 - 16).top(19), nav < 0 ? "暂无终端插件" : "暂无活动任务", "pale");
        } else {
            int height = Math.min(43, (body.h - 24) / 3);
            int space = Math.min(28, (body.h - height * 3) / 2);
            PanelRect tree = body.center(body.w, height * 3 + space * 2);
            int first = 0;
            while (first < count) {
                String source = model.tasks.get(first).pluginId();
                int last = first;
                while (last + 1 < count && model.tasks.get(last + 1).pluginId().equals(source)) last++;
                PanelRect a = tree.column(first, count, 6), b = tree.column(last, count, 6);
                int w = Math.min(112, a.w);
                PanelRect top = new PanelRect(a.x, tree.y, b.right() - a.x, height).center(w, height);
                int y = top.end() + space / 2;
                int x1 = a.x + a.w / 2, x2 = b.x + b.w / 2;
                ui.fill(new PanelRect(x1, y, x2 - x1 + 1, 1), "cyan");
                ui.fill(new PanelRect(top.x + w / 2, top.end(), 1, space / 2 + 1), "cyan");
                for (int i = first; i <= last; i++) {
                    PanelRect area = tree.column(i, count, 6);
                    link(new PanelRect(area.x, y, area.w, space - space / 2), "cyan");
                    branch(area.center(w, area.h), i, height, space);
                }
                node(top, "来源插件", source, pluginPage(source), "cyan", PanelIcon.PLUGINS);
                first = last + 1;
            }
        }
        if (count > 0) ui.label(field.bottom(16), count < model.tasks.size()
            ? "更多任务请查看任务队列" : "点击节点查看详情", "muted");
    }

    private String pluginPage(String id) {
        for (int i = 0; i < model.entries.size(); i++) {
            if (id.equals(model.entries.get(i).key.pluginId())) return "entry:" + i;
        }
        return "page:PLUGINS";
    }

    private void branch(PanelRect group, int index, int height, int space) {
        TaskSnapshot task = model.tasks.get(index);
        PanelRect middle = group.below(height + space).top(height);
        PanelRect bottom = group.bottom(height);
        int related = -1, pending = 0;
        for (int i = 0; i < model.restrictions.size(); i++) {
            if (model.restrictions.get(i).taskId().equals(task.taskId())) {
                if (related < 0) related = i;
                pending++;
            }
        }
        link(group.above(height).bottom(space), related < 0 ? "mint" : "gold");
        node(middle, ConsoleSelection.state(task.state()), task.taskId().value(), "task:" + index, "mint", PanelIcon.TASKS);
        if (related >= 0) {
            UnresolvedRestriction item = model.restrictions.get(related);
            node(bottom, "待核对 " + pending, item.reasonCode(), "review:" + related, "gold", PanelIcon.RESTRICTIONS);
        } else {
            node(bottom, "当前步骤", task.currentStepId().isPresent() ? task.currentStepId().get().value() : "未提供",
                "task:" + index, "cyan", PanelIcon.DEVICE);
        }
    }

    private void link(PanelRect r, String tone) {
        ui.fill(r.center(1, r.h), tone);
        ui.fill(r.bottom(4).center(5, 1), tone);
        ui.fill(r.bottom(2).center(3, 1), tone);
    }

    private void node(PanelRect rect, String type, String detail, String action, String tone, PanelIcon symbol) {
        ui.box(rect, ui.over(rect) ? "high" : "panel", false);
        ui.fill(rect.left(3), tone);
        PanelRect text = rect.pad(5, 3);
        PanelRect heading = text.top(text.h - 13);
        symbol.paint(ui, heading.left(20));
        ui.label(heading.after(23), type, "ink");
        PanelRect strip = text.bottom(13);
        ui.fill(strip, "tile");
        ui.label(strip.after(3), detail, "ink");
        if (ui.over(rect)) ui.hint = type + "   " + detail;
        ui.target(rect, action);
    }
}
