package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.model.ItemKey;

/** Draws one mounted declaration into a caller-supplied canvas. An empty host draws nothing. */
final class PanelRenderer {
    private final PluginLayout content = new PluginLayout();
    private final PanelInput input = new PanelInput();
    private final PanelDrag drag = new PanelDrag();

    public String hit(int x, int y) { return input.click(x, y); }

    Optional<PanelInput.Drop> drop(PanelFrame model, int x, int y, Supplier<Optional<ItemKey>> source) {
        return drag.active() ? Optional.empty() : input.drop(model, x, y, source);
    }

    boolean acceptsDrops() { return !drag.active() && input.acceptsDrops(); }

    PanelDrag drag() { return drag; }

    TreeViewport tree() { return content.visibleTree(); }

    public void draw(PanelCanvas canvas, PanelFrame model, int width, int height, int mouseX, int mouseY) {
        List<PanelWidgets.Target> targets = input.begin();
        content.begin(model);
        if (model.entry == null || width < 120 || height < 80) {
            drag.clear();
            return;
        }
        PanelLayout layout = drag.layout(model, width, height);
        PanelWidgets ui = new PanelWidgets(canvas, model.theme, targets, mouseX, mouseY);
        details(ui.within(layout.page), model, layout.page);
        if (!model.layout.locked && !model.layout.filled && (width > 330 || model.acceptsItems())) {
            handle(ui, layout, "west", "调整左侧留位");
            handle(ui, layout, "east", "调整右侧留位");
        }
        if (!model.modal && !model.stopped) input.publish(model);
    }

    private void handle(PanelWidgets ui, PanelLayout layout, String side, String hint) {
        PanelRect r = layout.edge(side);
        boolean vertical = r.h > r.w;
        boolean hot = ui.over(r) || drag.active(side);
        ui.fill(r, hot ? "high" : "shell");
        if ("west".equals(side) || "east".equals(side)) ui.border(r, "rim");
        PanelRect thumb = vertical ? r.center(5, 28) : r.center(28, 5);
        ui.box(thumb, "tile", true);
        for (int i = 4; i < 26; i += 4) {
            ui.fill(vertical ? thumb.below(i).top(2).pad(1, 0) : thumb.after(i).left(2).pad(0, 1),
                hot ? "accent" : "shade");
        }
        if (hot) ui.hint = hint;
        ui.target(r, "drag:" + side);
    }

    private void details(PanelWidgets ui, PanelFrame m, PanelRect area) {
        ui.box(area, "screen", true);
        PanelRect inside = area.pad(5);
        if (inside.w <= 2 || inside.h < 20) return;
        List<Line> lines = new ArrayList<>();
        int width = inside.w - 2;
        ConsoleSlots.Entry entry = m.entry;
        wrap(ui, lines, width, entry.title, "accent");
        for (String line : entry.lines) wrap(ui, lines, width, line, "ink");
        int index = 0;
        for (String name : entry.actions.values()) lines.add(new Line(name, "info", "activate:" + index++));
        int step = ui.line + 7;
        int perPage = Math.max(1, inside.h / step);
        int graphicPages = content.pages(entry.panel.layout(), inside.above(20).below(18));
        if (lines.isEmpty() && graphicPages == 0) return;
        if (graphicPages > 0 || lines.size() > perPage) {
            perPage = Math.max(1, (inside.h - 20) / step);
            int last = graphicPages - 1 + (lines.size() + perPage - 1) / perPage;
            int page = Math.min(last, m.detailPage);
            PanelRect bar = inside.bottom(18);
            ui.button(bar.left(48), "上一页", page > 0 ? "detail:" + (page - 1) : null);
            ui.center(bar.pad(49, 0), "详情  " + (page + 1) + " / " + (last + 1), "dim");
            ui.button(bar.right(48), "下一页", page < last ? "detail:" + (page + 1) : null);
            inside = inside.above(20);
            if (page < graphicPages) {
                ui.label(inside.top(16), entry.title, "cyan");
                content.draw(ui, inside.below(18), page);
                return;
            }
        }
        int start = Math.min(m.detailPage - graphicPages, (lines.size() - 1) / perPage) * perPage;
        int visible = Math.min(perPage, lines.size() - start);
        int height = Math.min(30, inside.h / visible);
        for (int i = 0; i < visible; i++) {
            Line line = lines.get(start + i);
            PanelRect row = inside.below(i * height).top(height);
            if (line.action != null) ui.button(row.pad(0, 1), line.text, line.action, line.tone);
            else {
                if (i % 2 == 1) ui.fill(row, "plate");
                ui.label(row.pad(1, 0), line.text, "accent".equals(line.tone) ? "cyan" : "white");
            }
        }
    }

    private static void wrap(PanelWidgets ui, List<Line> output, int width, String value, String tone) {
        String text = PanelWidgets.plain(value);
        for (int start = 0; start < text.length();) {
            int end = ui.lineEnd(text, start, width);
            if (end == start) break;
            output.add(new Line(text.substring(start, end), tone, null));
            start = end;
        }
    }

    private static final class Line {
        final String text, tone, action;
        Line(String text, String tone, String action) {
            this.text = text;
            this.tone = tone;
            this.action = action;
        }
    }
}
