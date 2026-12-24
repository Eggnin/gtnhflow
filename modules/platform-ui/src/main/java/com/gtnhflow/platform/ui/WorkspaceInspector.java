package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.ui.UiCell;
import com.gtnhflow.api.publicapi.ui.UiForm;
import com.gtnhflow.api.publicapi.ui.UiWorkspace;

/** Selected object, editable amount, highlighted differences and one explicit primary action. */
final class WorkspaceInspector {
    private WorkspaceInspector() {}

    static void draw(Desk d, PanelWidgets ui, DeskLayout l, PanelFrame frame, UiWorkspace board,
        UiForm form, PluginLayout content, List<Map.Entry<String, String>> buttons) {
        DeskPaint.pane(ui, l.inspector);
        PanelRect pane = l.inspector.pad(1);
        PanelRect bar = pane.top(l.control);
        DeskPaint.heading(ui, bar, form.detailTitle(), "");
        PanelRect r = pane.below(l.control).pad(l.gap + 1, l.gap);
        UiCell root = frame.entry.panel.layout().cells().get(0);
        PanelRect card = r.top(l.shortScreen ? 21 : 27);
        selection(ui, card, root);
        r = r.below(card.h + l.gap);
        if (!form.counters().isEmpty()) {
            UiForm.Counter field = form.counters().get(0);
            counter(d, ui, frame, r.top(l.control), field, board.suggestedMax);
            r = r.below(l.control + l.gap);
        }

        boolean hasPrimary = !buttons.isEmpty();
        // Never put a new confirmation under the pointer that just opened the review.
        boolean review = form.confirmation();
        PanelRect submit = review ? r.top(l.control + 3) : r.bottom(l.control + 3);
        if (hasPrimary) r = review ? r.below(submit.h + 2) : r.above(submit.h + 2);
        if (buttons.size() > 1) {
            int n = buttons.size() - 1;
            PanelRect strip = r.bottom(l.control);
            for (int i = 0; i < n; i++) {
                Map.Entry<String, String> action = buttons.get(i);
                DeskPaint.button(ui, DeskLayout.column(strip, i, n, 2), action.getValue(),
                    d.input.bind("secondary." + i, () -> d.editor.submit(d, frame, action.getKey(), false)), false);
            }
            r = r.above(strip.h + 2);
        }
        boolean ready = true;
        if (form.confirmation()) {
            ready = DeskForms.paragraphs(ui, r, frame.entry.lines, d.input, "review.text", d.editor.textPage,
                page -> d.editor.textPage = page);
        } else {
            if (!board.deficits().isEmpty() && r.h >= 44) {
                int h = Math.min(48, r.h - ui.line - 4);
                differences(d, ui, r.top(h), frame, board, content);
                r = r.below(h + 2);
            }
            int factsHeight = (ui.line + 3) * board.facts().size();
            if (factsHeight > 0 && r.h >= factsHeight + 16) {
                PanelRect facts = r.bottom(factsHeight);
                for (Map.Entry<String, String> fact : board.facts().entrySet()) {
                    PanelRect line = facts.top(ui.line + 3);
                    int right = Math.min(line.w / 2, ui.canvas.width(fact.getValue()));
                    ui.label(line.before(right + 2), fact.getKey(), "mid");
                    ui.right(line.right(right), fact.getValue(), "ink");
                    if (ui.over(line)) ui.tooltip(fact.getKey() + "  " + fact.getValue());
                    facts = facts.below(line.h);
                }
                r = r.above(factsHeight + 2);
            }
            notes(d, ui, r, frame, board);
        }
        if (hasPrimary) {
            Map.Entry<String, String> primary = buttons.get(buttons.size() - 1);
            DeskPaint.button(ui, submit, primary.getValue(), ready
                ? d.input.bind(review ? "approve.form" : "primary", () -> d.editor.submit(d, frame, primary.getKey(), true)) : null, true);
            if (!ready && ui.over(submit)) ui.tooltip("请翻到最后一页核对完整内容");
        }
    }

    private static void selection(PanelWidgets ui, PanelRect r, UiCell root) {
        ItemKey key = root.slot().flatMap(SlotSnapshot::itemKey).orElse(null);
        PanelRect icon = r.left(r.h);
        DeskPaint.slot(ui, icon);
        if (key != null) ui.item(icon.pad(2), key);
        else if (root.dropId().isPresent()) ui.center(icon, "+", "countInk");
        else DeskPaint.Mark.GRAPH.paint(ui, icon, "countInk");
        PanelRect title = r.after(r.h + 4);
        ui.label(title, key == null ? root.label() : ui.canvas.itemLabel(key), "ink");
        if (root.dropId().isPresent()) ui.itemTarget(r, null, root.dropId().get());
        if (ui.over(r)) ui.tooltip(key == null ? root.label() : ui.canvas.itemLabel(key) + "  " + key);
    }

    private static void counter(Desk d, PanelWidgets ui, PanelFrame frame, PanelRect r, UiForm.Counter field,
        long max) {
        int step = Math.min(18, r.h);
        String id = "field:" + field.id;
        PanelRect amount = r.before(26);
        DeskPaint.button(ui, amount.left(step), "-", d.input.bind("quantity.less", () -> {
            d.editor.adjust(field, -1);
            d.editor.applyEdit(d, frame);
        }), false);
        PanelRect edit = amount.pad(step + 1, 0);
        ui.fill(edit, "well");
        ui.border(edit, !d.editor.valid(field) ? "bad" : d.editor.editing(id) || ui.over(edit) ? "accent" : "edge");
        ui.center(edit.pad(1, 0), d.editor.value(field) + (d.editor.editing(id) ? "_" : ""), "ink");
        ui.target(edit, d.input.bind(id, () -> d.editor.focus(id)));
        if (ui.over(edit)) ui.tooltip(field.label + "  " + d.editor.value(field) + " · 输入后按 Enter 更新");
        DeskPaint.button(ui, amount.right(step), "+", d.input.bind("quantity.more", () -> {
            d.editor.adjust(field, 1);
            d.editor.applyEdit(d, frame);
        }), false);
        DeskPaint.button(ui, r.right(24), "最大", field.accepts(max) ? d.input.bind("quantity.max", () -> {
            d.editor.preset(field, max);
            d.editor.applyEdit(d, frame);
        }) : null, false);
        if (ui.over(r.right(24))) ui.tooltip(max > 0 ? "已知库存可支持的理论上限 " + max + "，仍须预览核对" : "当前无法估算可用上限");
    }

    private static void differences(Desk d, PanelWidgets ui, PanelRect r, PanelFrame frame,
        UiWorkspace board, PluginLayout content) {
        int size = board.deficits().size();
        int index = Math.floorMod(d.editor.alertIndex, size);
        Map.Entry<Integer, Long> row = new ArrayList<>(board.deficits().entrySet()).get(index);
        PanelRect title = r.top(14);
        int more = size > 1 ? 29 : 0;
        ui.fill(title, "tile");
        ui.label(title.before(more).pad(2, 0), board.alertsTitle, "ink");
        if (size > 1) {
            DeskPaint.button(ui, title.before(15).right(14), "", d.input.bind("alert.prev",
                () -> d.editor.alertIndex = Math.floorMod(index - 1, size)), false, DeskPaint.Mark.LEFT);
            DeskPaint.button(ui, title.right(14), "", d.input.bind("alert.next",
                () -> d.editor.alertIndex = (index + 1) % size), false, DeskPaint.Mark.RIGHT);
            d.input.wheel(r, delta -> d.editor.alertIndex = Math.floorMod(index + delta, size));
        }
        SlotSnapshot item = frame.entry.panel.layout().cells().get(row.getKey()).slot().get();
        long missing = row.getValue(), available = item.count() - missing;
        PanelRect body = r.below(15);
        PanelRect icon = body.above(4).left(17);
        if (item.itemKey().isPresent()) ui.item(icon, item.itemKey().get());
        String name = item.itemKey().map(ui.canvas::itemLabel).orElse("");
        PanelRect text = body.after(20).above(4);
        String amount = "缺 " + missing;
        int w = Math.min(text.w / 2, ui.canvas.width(amount));
        ui.label(text.before(w + 2).top(ui.line + 1), name, "ink");
        ui.right(text.right(w).top(ui.line + 1), amount, "bad");
        if (text.h >= ui.line * 2 + 1) ui.label(text.bottom(ui.line), available + " / " + item.count(), "mid");
        PanelRect meter = body.bottom(3);
        ui.fill(meter, "well");
        ui.fill(meter.left((int) (meter.w * ((double) available / item.count()))), "warn");
        if (ui.over(body)) ui.tooltip(name + "  " + available + " / " + item.count() + "  " + amount
            + "  ·  点击定位  " + (index + 1) + "/" + size);
        ui.target(body, d.input.bind("alert.locate", () -> content.locate(row.getKey())));
    }

    private static void notes(Desk d, PanelWidgets ui, PanelRect r, PanelFrame frame, UiWorkspace board) {
        if (r.h < ui.line || frame.entry.lines.isEmpty()) return;
        List<String> lines = DeskPaint.wrap(ui, r.w, frame.entry.lines);
        int step = ui.line + 2;
        int limit = Math.min(lines.size(), Math.max(1, r.h / step));
        for (int i = 0; i < limit; i++) ui.label(r.below(step * i).top(step), lines.get(i), i == 0 ? "ink" : "mid");
        if (ui.over(r)) ui.tooltip("查看完整说明");
        ui.target(r, d.input.bind("notes", () -> {
            List<String> full = new ArrayList<>(frame.entry.lines);
            board.facts().forEach((key, value) -> full.add(key + "  " + value));
            d.dialogTitle = frame.entry.title;
            d.dialogLines = full;
            d.show(Desk.Overlay.MESSAGE);
        }));
    }
}
