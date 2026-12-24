package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

import com.gtnhflow.api.publicapi.ui.UiForm;
import com.gtnhflow.api.publicapi.ui.UiLayout;

/** Two-pane picker. Clipped rows, page links and item drops share the same pixel bounds. */
final class DeskForms {
    private DeskForms() {}

    static void draw(Desk d, PanelWidgets ui, DeskLayout l, PanelFrame frame, PluginLayout content) {
        UiForm form = frame.entry.panel.form().get();
        d.editor.bind(frame.entry, form);
        UiLayout layout = frame.entry.panel.layout();
        if (layout.isTree()) graph(d, ui.within(l.list), l, form, layout, content);
        else choices(d, ui.within(l.list), l, frame, form);
        details(d, ui.within(l.detail), l, frame, form, layout);
    }

    private static void graph(Desk d, PanelWidgets ui, DeskLayout l, UiForm form, UiLayout layout, PluginLayout content) {
        DeskPaint.pane(ui, l.list);
        PanelRect box = l.list.pad(1);
        DeskPaint.heading(ui, box.top(l.control), form.caption(), "Home 复位");
        PanelRect view = box.below(l.control + 2).above(l.control + 3).pad(2);
        ui.fill(view, "well");
        int step = 12;
        for (int x = 2; x < view.w; x += step) {
            for (int y = 2; y < view.h; y += step) ui.fill(view.after(x).below(y).left(1).top(1), "grid");
        }
        int pages = content.pages(layout, view);
        d.editor.treePage = Math.min(d.editor.treePage, Math.max(0, pages - 1));
        content.draw(ui.within(view), view, d.editor.treePage);
        PanelRect footer = box.bottom(l.control);
        if (pages > 1) DeskPaint.pager(ui, footer, d.editor.treePage, pages, d.input, "tree", p -> d.editor.treePage = p);
        else ui.center(footer, "滚轮缩放 · 中键平移", "dim");
    }

    private static void choices(Desk d, PanelWidgets ui, DeskLayout l, PanelFrame frame, UiForm form) {
        DeskPaint.pane(ui, l.list);
        FormEditor editor = d.editor;
        List<UiForm.Row> rows = editor.filter(form, ui.canvas);
        PanelRect area = l.list.pad(1);
        PanelRect bar = area.top(l.control + 1);
        boolean search = editor.editing("search") || !editor.query().isEmpty();
        PanelRect field = bar.before(bar.h + 1);
        if (search) {
            ui.fill(field, "well");
            ui.label(field.pad(4, 0), editor.query() + (editor.editing("search") ? "_" : ""), "ink");
            ui.border(field, editor.editing("search") ? "accent" : "edge");
            ui.target(field, d.input.bind("search", () -> editor.focus("search")));
            DeskPaint.button(ui, bar.right(bar.h), "", d.input.bind("search.clear", editor::resetSearch), false,
                DeskPaint.Mark.CLOSE);
        } else {
            DeskPaint.heading(ui, field, form.caption(),
                Integer.toString(rows.size()));
            DeskPaint.button(ui, bar.right(bar.h), "", d.input.bind("search", () -> editor.focus("search")),
                false, DeskPaint.Mark.SEARCH);
            if (ui.over(bar.right(bar.h))) ui.tooltip("按物品标识、格号或来源坐标搜索");
        }
        PanelRect list = area.below(bar.h + 1).pad(2);
        if (rows.isEmpty()) {
            DeskPaint.empty(ui, list, editor.filtering(form) ? "搜索中" : search ? "没有匹配项" : form.emptyHint());
            return;
        }
        int columns = 1;
        int height = l.shortScreen ? 24 : 27;
        boolean paged = rows.size() > columns * Math.max(1, list.h / height);
        if (paged) list = list.above(l.control + 3);
        int perPage = Math.max(1, list.h / height) * columns;
        if (paged) height = list.h / Math.max(1, perPage / columns);
        int pages = 1 + (rows.size() - 1) / perPage;
        editor.listPage = Math.min(pages - 1, editor.listPage);
        int current = editor.listPage;
        int offset = current * perPage;
        final PanelRect viewport = list;
        int visible = Math.min(rows.size() - offset, perPage);
        for (int i = 0; i < visible; i++) {
            PanelRect line = viewport.below(i / columns * height).top(height - 1);
            PanelRect r = DeskLayout.column(line, i % columns, columns, 2);
            UiForm.Row row = rows.get(offset + i);
            String id = d.input.bind("choice." + (offset + i), () -> editor.submit(d, frame, row.commandId, false));
            choice(ui, r, row, id, i);
        }
        if (paged) {
            DeskPaint.pager(ui, area.bottom(l.control).pad(2, 0), current, pages, d.input, "list", p -> editor.listPage = p);
            d.input.wheel(area, delta -> editor.listPage = PanelLayout.clamp(current + delta, 0, pages - 1));
        }
    }

    private static void choice(PanelWidgets ui, PanelRect r, UiForm.Row row, String id, int index) {
        String title = row.icon().map(ui.canvas::itemLabel).orElse(row.title);
        ui.fill(r, row.selected ? "selected" : ui.over(r) ? "high" : index % 2 == 0 ? "well" : "panel");
        if (row.selected || ui.over(r)) ui.fill(r.left(2), row.selected ? "accent" : "dim");
        PanelRect icon = r.after(4).left(18).center(18, 18);
        DeskPaint.slot(ui, icon);
        if (row.icon().isPresent()) ui.item(icon.pad(1), row.icon().get());
        else PanelIcon.FLUID.paint(ui, icon.pad(1));
        PanelRect text = r.after(26).before(4);
        int tail = Math.min(text.w / 2, ui.canvas.width(row.value) + 1);
        ui.right(text.right(tail), row.value, "accent");
        ui.label(text.before(tail + 2).top(text.h / 2), title, "ink");
        ui.label(text.before(tail + 2).bottom(text.h / 2), row.detail, "dim");
        if (ui.over(r)) ui.tooltip(title + "  ·  " + row.title + "  ·  " + row.detail + "  ·  " + row.value);
        ui.target(r, id);
    }

    private static void details(Desk d, PanelWidgets ui, DeskLayout l, PanelFrame frame, UiForm form, UiLayout layout) {
        DeskPaint.pane(ui, l.detail);
        PanelRect box = l.detail.pad(1);
        boolean hasTarget = d.editor.highlighted != null || !form.counters().isEmpty();
        DeskPaint.heading(ui, box.top(l.control + 1), form.detailTitle(), "");
        PanelRect remaining = box.below(l.control + 1).pad(l.gap + 1, l.gap);
        if (!layout.isTree() && !layout.cells().isEmpty()) {
            PanelRect drop = remaining.top(l.shortScreen ? 25 : 32);
            PluginLayout.cell(ui, drop, layout.cells().get(0));
            remaining = remaining.below(drop.h + l.gap);
        } else if (!layout.isTree() && d.editor.highlighted != null && remaining.h >= 100) {
            int height = remaining.h >= 150 ? 34 : 24;
            summary(ui, remaining.top(height), d.editor.highlighted);
            remaining = remaining.below(height + l.gap);
        }
        List<Map.Entry<String, String>> actions = new ArrayList<>(frame.entry.actions.entrySet());
        int number = actions.size();
        int widest = 0;
        for (Map.Entry<String, String> action : actions) widest = Math.max(widest, ui.canvas.width(action.getValue()) + 7);
        int columns = Math.max(1, Math.min(number, (remaining.w + 2) / (widest + 2)));
        int lines = (number + columns - 1) / columns;
        int h = Math.max(0, lines * (l.control + 2) - 2);
        PanelRect strip = form.confirmation() ? remaining.top(h) : remaining.bottom(h);
        remaining = form.confirmation() ? remaining.below(h + l.gap) : remaining.above(h + l.gap);
        List<UiForm.Counter> fields = form.counters();
        int line = l.control + 3;
        int fieldHeight = fields.size() * line;
        PanelRect counters = remaining.bottom(fieldHeight);
        for (int i = 0; i < fields.size(); i++) {
            PanelRect field = counters.below(i * line).top(l.control);
            counter(d, ui, field, fields.get(i));
        }
        remaining = remaining.above(fieldHeight);
        if (fields.size() == 1 && remaining.h >= 61) {
            int taken = presets(d, ui, remaining.bottom(l.control - 2), fields.get(0));
            if (taken > 0) remaining = remaining.above(taken + 4);
        }
        if (d.editor.highlighted == null && !hasTarget && !form.confirmation() && !d.host.tools().isEmpty()
            && remaining.h >= l.control + 40) {
            DeskPaint.button(ui, remaining.bottom(l.control), "管理设备",
                d.input.bind("link.devices", () -> d.page(Desk.Page.DEVICES)), false, DeskPaint.Mark.KEY);
            remaining = remaining.above(l.control + 3);
        }
        boolean read = paragraphs(ui, remaining, frame.entry.lines, d.input, "description", d.editor.textPage,
            p -> d.editor.textPage = p);
        for (int i = 0; i < number; i++) {
            Map.Entry<String, String> action = actions.get(i);
            boolean primary = i == number - 1;
            int row = i / columns;
            PanelRect lane = strip.below(row * (l.control + 2)).top(l.control);
            PanelRect r = DeskLayout.column(lane, i % columns, Math.min(columns, number - row * columns), 2);
            String id = primary && form.confirmation() && !read ? null
                : d.input.bind((form.confirmation() ? "approve." : "button.") + i,
                    () -> d.editor.submit(d, frame, action.getKey(), primary));
            DeskPaint.button(ui, r, action.getValue(), id, primary);
        }
    }

    private static void summary(PanelWidgets ui, PanelRect r, UiForm.Row row) {
        ui.fill(r, "well");
        PanelRect icon = r.left(r.h);
        ui.fill(icon, "high");
        if (row.icon().isPresent()) ui.item(icon.pad(3), row.icon().get());
        else PanelIcon.FLUID.paint(ui, icon.pad(3));
        PanelRect caption = r.after(icon.w + 5).before(4);
        String title = row.icon().map(ui.canvas::itemLabel).orElse(row.title);
        ui.label(caption.top(r.h / 2), title, "ink");
        ui.label(caption.bottom(r.h / 2), row.value, "accent");
        if (ui.over(r)) ui.tooltip(row.title);
    }

    private static int presets(Desk d, PanelWidgets ui, PanelRect lane, UiForm.Counter field) {
        long[] options = { 1, 8, 16, 64 };
        int size = 0;
        for (long n : options) if (field.accepts(n)) size++;
        if (size < 2) return 0;
        int index = 0;
        for (long n : options) {
            if (!field.accepts(n)) continue;
            PanelRect r = DeskLayout.column(lane, index++, size, 3);
            String label = Long.toString(n);
            String action = d.input.bind("preset." + n, () -> d.editor.preset(field, n));
            DeskPaint.button(ui, r, label, action, false);
            if (d.editor.value(field).equals(label)) ui.fill(r.bottom(2), "accent");
        }
        return lane.h;
    }

    private static void counter(Desk d, PanelWidgets ui, PanelRect r, UiForm.Counter field) {
        String id = "field:" + field.id;
        int side = Math.min(24, r.h + 2);
        int label = Math.min(r.w / 3, Math.max(30, ui.canvas.width(field.label) + 5));
        ui.label(r.left(label), field.label, "mid");
        PanelRect controls = r.after(label);
        DeskPaint.button(ui, controls.left(side), "-", d.input.bind(id + ".minus", () -> d.editor.adjust(field, -1)), false);
        PanelRect box = controls.pad(side + 2, 0);
        boolean editing = d.editor.editing(id);
        ui.fill(box, "well");
        ui.border(box, !d.editor.valid(field) ? "bad" : editing || ui.over(box) ? "accent" : "edge");
        ui.center(box.pad(2, 0), d.editor.value(field) + (editing ? "_" : ""), "ink");
        ui.target(box, d.input.bind(id, () -> d.editor.focus(id)));
        DeskPaint.button(ui, controls.right(side), "+", d.input.bind(id + ".plus", () -> d.editor.adjust(field, 1)), false);
        d.input.wheel(controls, delta -> d.editor.adjust(field, -delta));
    }

    /** A confirmation is enabled only once its complete explanation can be read. */
    static boolean paragraphs(PanelWidgets ui, PanelRect r, List<String> lines, DeskInput input, String id, int page,
        IntConsumer set) {
        int line = ui.line + (r.h > 90 ? 6 : 3);
        List<String> wrapped = DeskPaint.wrap(ui, r.w - 2, lines);
        if (wrapped.isEmpty()) return true;
        int per = Math.max(1, r.h / line);
        if (wrapped.size() > per) per = Math.max(1, (r.h - 18) / line);
        int pages = 1 + (wrapped.size() - 1) / per;
        int current = Math.min(pages - 1, page);
        if (pages > 1) {
            DeskPaint.pager(ui, r.bottom(16), current, pages, input, id, set);
            input.wheel(r, delta -> set.accept(PanelLayout.clamp(current + delta, 0, pages - 1)));
        }
        int first = current * per;
        for (int i = first; i < Math.min(first + per, wrapped.size()); i++) {
            ui.label(r.below((i - first) * line).top(line), wrapped.get(i), i == 0 ? "ink" : "mid");
        }
        return current + 1 == pages && r.h >= ui.line;
    }
}
