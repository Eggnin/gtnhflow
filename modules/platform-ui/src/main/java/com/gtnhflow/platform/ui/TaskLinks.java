package com.gtnhflow.platform.ui;

import java.util.Arrays;
import java.util.BitSet;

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
                PanelRect group = new PanelRect(a.x, tree.y, b.right() - a.x, tree.h);
                new Group(first, last - first + 1).draw(group, height, space);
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

    private final class Group implements PanelTree.Painter {
        private final int first, count;
        private final int[] related, pending;

        Group(int first, int count) {
            this.first = first;
            this.count = count;
            related = new int[count];
            pending = new int[count];
            Arrays.fill(related, -1);
            for (int i = 0; i < count; i++) {
                TaskSnapshot task = model.tasks.get(first + i);
                for (int j = 0; j < model.restrictions.size(); j++) {
                    if (model.restrictions.get(j).taskId().equals(task.taskId())) {
                        if (related[i] < 0) related[i] = j;
                        pending[i]++;
                    }
                }
            }
        }

        void draw(PanelRect group, int height, int space) {
            int[] parents = new int[count * 2 + 1];
            parents[0] = -1;
            for (int i = 2; i < parents.length; i += 2) parents[i] = i - 1;
            int stride = (group.w + 6) / count;
            int width = Math.min(112, stride - 6);
            PanelTree tree = new PanelTree(parents, -1, new BitSet(), PanelTree.Direction.DOWN,
                width, height, stride - width, space);
            tree.draw(ui, new PanelCamera(group).pan((group.w - tree.width) / 2, 0), this);
        }

        public void edge(PanelWidgets paint, int index, PanelRect parent, PanelRect child) {
            int a = parent.x + parent.w / 2, b = child.x + child.w / 2;
            int y = (parent.end() + child.y) / 2;
            String tone = index % 2 == 1 ? "cyan" : related[index / 2 - 1] < 0 ? "mint" : "gold";
            paint.fill(new PanelRect(a, parent.end(), 1, y - parent.end() + 1), tone);
            paint.fill(new PanelRect(Math.min(a, b), y, Math.abs(a - b) + 1, 1), tone);
            paint.fill(new PanelRect(b, y, 1, child.y - y), tone);
            paint.fill(new PanelRect(b - 2, child.y - 3, 5, 1), tone);
            paint.fill(new PanelRect(b - 1, child.y - 2, 3, 1), tone);
        }

        public void node(PanelWidgets paint, int index, PanelRect bounds) {
            if (index == 0) {
                String source = model.tasks.get(first).pluginId();
                card(paint, bounds, "来源插件", source, pluginPage(source), "cyan", PanelIcon.PLUGINS);
                return;
            }
            int offset = (index - 1) / 2;
            TaskSnapshot task = model.tasks.get(first + offset);
            String action = "task:" + (first + offset);
            if (index % 2 == 1) {
                card(paint, bounds, ConsoleSelection.state(task.state()), task.taskId().value(), action, "mint", PanelIcon.TASKS);
            } else if (related[offset] >= 0) {
                int row = related[offset];
                card(paint, bounds, "待核对 " + pending[offset], model.restrictions.get(row).reasonCode(),
                    "review:" + row, "gold", PanelIcon.RESTRICTIONS);
            } else {
                card(paint, bounds, "当前步骤", task.currentStepId().isPresent() ? task.currentStepId().get().value()
                    : "未提供", action, "cyan", PanelIcon.DEVICE);
            }
        }
    }

    private static void card(PanelWidgets ui, PanelRect rect, String type, String detail, String action, String tone, PanelIcon symbol) {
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
