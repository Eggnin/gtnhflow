package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.ui.UiForm;
import com.gtnhflow.api.publicapi.ui.UiLayout;
import com.gtnhflow.api.publicapi.ui.UiProgress;
import com.gtnhflow.api.publicapi.ui.UiWorkspace;

/** One work area: local selections and activity, continuous diagram, current selection inspector. */
final class WorkspaceView {
    private WorkspaceView() {}

    static void draw(Desk d, PanelWidgets ui, DeskLayout l, PanelFrame frame, PluginLayout content) {
        UiForm form = frame.entry.panel.form().get();
        UiWorkspace workspace = frame.entry.panel.workspace().get();
        List<Map.Entry<String, String>> buttons = new ArrayList<>(frame.entry.actions.entrySet());
        d.editor.bind(frame.entry, form);
        picker(d, ui.within(l.picker), l, frame, form, buttons.subList(0, workspace.toolCount));
        activity(d, ui.within(l.activity), l, workspace);
        diagram(d, ui.within(l.diagram), l, frame.entry.panel.layout(), workspace, content);
        WorkspaceInspector.draw(d, ui.within(l.inspector), l, frame, workspace, form, content,
            buttons.subList(workspace.toolCount, buttons.size()));
    }

    private static void picker(Desk d, PanelWidgets ui, DeskLayout l, PanelFrame frame, UiForm form,
        List<Map.Entry<String, String>> tools) {
        DeskPaint.pane(ui, l.picker);
        PanelRect inner = l.picker.pad(1);
        PanelRect bar = inner.top(l.control);
        PanelRect field = bar.before(l.control);
        FormEditor editor = d.editor;
        boolean searching = editor.editing("search") || !editor.query().isEmpty();
        if (searching) {
            ui.fill(field, "well");
            ui.border(field, "accent");
            ui.label(field.pad(2, 0), editor.query() + (editor.editing("search") ? "_" : ""), "ink");
            ui.target(field, d.input.bind("search", () -> editor.focus("search")));
            DeskPaint.button(ui, bar.right(l.control), "", d.input.bind("clear.search", editor::resetSearch),
                false, DeskPaint.Mark.CLOSE);
        } else {
            ui.fill(field, "tile");
            ui.label(field.pad(3, 0), form.caption(), "ink");
            DeskPaint.button(ui, bar.right(l.control), "", d.input.bind("search", () -> editor.focus("search")),
                false, DeskPaint.Mark.SEARCH);
            if (ui.over(bar.right(l.control))) ui.tooltip("搜索名称、物品标识或格号");
        }
        PanelRect area = inner.below(l.control + 1);
        if (!tools.isEmpty()) {
            PanelRect strip = area.bottom(l.control);
            for (int i = 0; i < tools.size(); i++) {
                Map.Entry<String, String> tool = tools.get(i);
                DeskPaint.button(ui, DeskLayout.column(strip, i, tools.size(), 1), tool.getValue(),
                    d.input.bind("picker." + i, () -> editor.submit(d, frame, tool.getKey(), false)), false);
            }
            area = area.above(l.control + 2);
        }
        List<UiForm.Row> rows = editor.filter(form, ui.canvas);
        int columns = Math.max(1, (area.w - 2) / TerminalSlot.STEP);
        int lines = Math.max(1, area.h / TerminalSlot.STEP);
        boolean multi = rows.size() > lines * columns;
        if (multi) {
            area = area.above(16);
            lines = Math.max(1, area.h / TerminalSlot.STEP);
        }
        int capacity = columns * lines;
        int pages = 1 + Math.max(0, rows.size() - 1) / capacity;
        editor.listPage = Math.min(pages - 1, editor.listPage);
        int first = editor.listPage * capacity;
        if (multi) {
            DeskPaint.pager(ui, new PanelRect(area.x, area.end() + 1, area.w, 14), editor.listPage, pages,
                d.input, "picker.page", p -> editor.listPage = p);
            d.input.wheel(area, delta -> editor.listPage = PanelLayout.clamp(editor.listPage + delta, 0, pages - 1));
        }
        if (rows.isEmpty()) {
            DeskPaint.empty(ui, area, editor.filtering(form) ? "搜索中" : searching ? "没有匹配项" : form.emptyHint());
            return;
        }
        PanelRect grid = area.center(columns * TerminalSlot.STEP, lines * TerminalSlot.STEP);
        for (int i = 0; i < capacity; i++) {
            PanelRect slot = new PanelRect(grid.x + i % columns * TerminalSlot.STEP,
                grid.y + i / columns * TerminalSlot.STEP, TerminalSlot.STEP, TerminalSlot.STEP);
            UiForm.Row row = first + i < rows.size() ? rows.get(first + i) : null;
            TerminalSlot.paint(ui, slot, row);
            if (row != null && !form.confirmation()) {
                ui.target(slot, d.input.bind("pick." + (first + i), () -> editor.submit(d, frame, row.commandId, false)));
            }
        }
    }

    private static void activity(Desk d, PanelWidgets ui, DeskLayout l, UiWorkspace board) {
        DeskPaint.pane(ui, l.activity);
        PanelRect box = l.activity.pad(1);
        PanelRect header = box.top(l.control);
        DeskPaint.heading(ui, header, board.activityTitle, box.w < 72 ? "" : Integer.toString(d.tasks.size()));
        ui.target(header, d.input.bind("queue", () -> d.page(Desk.Page.TASKS)));
        PanelRect list = box.below(l.control + 1);
        if (d.tasks.isEmpty()) {
            DeskPaint.empty(ui, list, "暂无任务");
            return;
        }
        int height = l.shortScreen ? 25 : 28;
        int count = Math.min(d.tasks.size(), Math.max(1, list.h / height));
        for (int i = 0; i < count; i++) {
            TaskSnapshot task = d.tasks.get(i);
            PanelRect r = list.below(i * height).top(height - 1);
            ui.fill(r, ui.over(r) ? "high" : "well");
            UiProgress progress = d.host.progress(task).orElse(null);
            String state = DeskPages.state(task.state());
            PanelRect text = r.pad(3, 0);
            String name = task.summary();
            if (progress != null && progress.icon().isPresent()) {
                ui.item(text.left(16), progress.icon().get());
                name = ui.canvas.itemLabel(progress.icon().get());
                text = text.after(18);
            }
            ui.label(text.top(r.h / 2), name, "ink");
            if (progress == null) ui.label(text.bottom(r.h / 2), state, "accent");
            else {
                PanelRect rail = text.bottom(3);
                ui.fill(rail, "edge");
                ui.fill(rail.left((int) (rail.w * Math.min(1d, (double) progress.received / progress.expected))), "ok");
                ui.label(text.bottom(r.h / 2).above(3), progress.received + " / " + progress.expected, "mid");
            }
            if (ui.over(r)) ui.tooltip(task.summary() + " · " + state + (progress == null ? "" : " " + progress.text));
            ui.target(r, d.input.bind("queue." + i, () -> {
                d.taskId = task.taskId();
                d.page(Desk.Page.TASKS);
            }));
        }
    }

    private static void diagram(Desk d, PanelWidgets ui, DeskLayout l, UiLayout layout, UiWorkspace board,
        PluginLayout content) {
        DeskPaint.pane(ui, l.diagram);
        PanelRect inner = l.diagram.pad(1);
        PanelRect bar = inner.top(l.control);
        boolean compact = bar.w < 120;
        int fitWidth = compact ? 25 : 35;
        int filterWidth = compact ? 34 : 49;
        DeskPaint.heading(ui, bar.before(fitWidth + filterWidth + 2), board.diagramTitle, "");
        PanelRect filter = bar.before(fitWidth + 1).right(filterWidth);
        DeskPaint.button(ui, filter, board.filterLabel, board.deficits().isEmpty() ? null :
            d.input.bind("filter", () -> d.editor.markedOnly = !d.editor.markedOnly), d.editor.markedOnly);
        PanelRect view = inner.below(l.control).above(l.control + 2);
        ui.fill(view, "well");
        for (int x = 5; x < view.w; x += 8) ui.fill(view.after(x).left(1), "grid");
        for (int y = 5; y < view.h; y += 8) ui.fill(view.below(y).top(1), "grid");
        TreeViewport tree = content.diagram(ui, view, layout, board, d.editor.markedOnly);
        DeskPaint.button(ui, bar.right(fitWidth), "全图", d.input.bind("fit", tree::reset), false);
        PanelRect controls = inner.bottom(l.control);
        int side = l.control;
        int group = side * 2 + 34;
        PanelRect zoom = controls.right(group);
        if (controls.w >= group + 38) {
            PanelRect overview = controls.left(Math.min(57, controls.w - group - 3));
            tree.overview(ui, overview);
            ui.target(overview, d.input.bind("overview", tree::reset));
            if (ui.over(overview)) ui.tooltip("重置视图 · Home");
        }
        DeskPaint.button(ui, zoom.left(side), "-", d.input.bind("zoom.out", () -> tree.zoomCenter(false)), false);
        ui.center(zoom.pad(side, 0), tree.percent() + "%", "mid");
        DeskPaint.button(ui, zoom.right(side), "+", d.input.bind("zoom.in", () -> tree.zoomCenter(true)), false);
        if (ui.over(zoom)) ui.tooltip("滚轮缩放 · 中键平移 · 右键折叠 · Shift + 右键聚焦");
    }
}
