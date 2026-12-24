package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.platform.ui.adapter.WidgetLayout.Pages;
import com.gtnhflow.platform.ui.adapter.WidgetLayout.Split;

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
        draw(canvas, model, width, height, mouseX, mouseY, null);
    }

    void draw(PanelCanvas canvas, PanelFrame model, int width, int height, int mouseX, int mouseY, Desk desk) {
        List<PanelWidgets.Target> targets = input.begin();
        content.begin(model);
        if (desk == null ? model.entry == null || width < 120 || height < 80 : width < 280 || height < 215) {
            drag.clear();
            if (desk != null) {
                desk.input.reset();
                PanelWidgets ui = new PanelWidgets(canvas, model.theme, targets, mouseX, mouseY);
                PanelRect screen = new PanelRect(0, 0, width, height);
                ui.fill(screen, "shell");
                ui.center(screen.above(22), "请调小界面缩放或放大窗口", "ink");
                DeskPaint.button(ui, screen.bottom(22), "返回游戏", desk.input.bind("close", () -> desk.closing = true), true);
                input.publish(model);
            }
            return;
        }
        PanelLayout layout = drag.layout(model, width, height);
        PanelWidgets ui = new PanelWidgets(canvas, model.theme, targets, mouseX, mouseY);
        if (desk == null) details(ui.within(layout.page), model, layout.page);
        else desk.renderer.draw(desk, ui, model, layout, width, height, targets, this, content);
        if (!model.layout.locked && !model.layout.filled && (desk == null || model.acceptsItems())
            && (width > 330 || model.acceptsItems())) {
            handle(ui, layout, "west", "调整左侧留位");
            handle(ui, layout, "east", "调整右侧留位");
        }
        if (desk != null && !ui.hint.isEmpty()) DeskPaint.tooltip(ui, width, height, mouseX, mouseY);
        if (desk != null || !model.modal && !model.stopped) input.publish(model);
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

    void details(PanelWidgets ui, PanelFrame m, PanelRect area) {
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
            Split footer = new Split(inside, true, 2, inside.h - 20, 0, 18);
            PanelRect bar = footer.second;
            PanelFlex.Track button = PanelFlex.Track.fixed(Math.min(48, (bar.w - 2) / 2));
            PanelRect[] parts = PanelFlex.columns(bar, 1, button, PanelFlex.Track.fill(0), button);
            ui.button(parts[0], "上一页", page > 0 ? "detail:" + (page - 1) : null);
            ui.center(parts[1], "详情  " + (page + 1) + " / " + (last + 1), "dim");
            ui.button(parts[2], "下一页", page < last ? "detail:" + (page + 1) : null);
            inside = footer.first;
            if (page < graphicPages) {
                ui.label(inside.top(16), entry.title, "cyan");
                content.draw(ui, inside.below(18), page);
                return;
            }
        }
        if (lines.isEmpty()) return;
        int textPage = Math.min(m.detailPage - graphicPages, (lines.size() - 1) / perPage);
        int visible = Math.min(perPage, lines.size() - textPage * perPage);
        int height = Math.min(30, inside.h / visible);
        int first = textPage * perPage;
        new Pages(lines.size(), perPage, height).draw(inside, textPage, (i, row) -> {
            Line line = lines.get(i);
            if (line.action != null) ui.button(row.pad(0, 1), line.text, line.action, line.tone);
            else {
                if ((i - first) % 2 == 1) ui.fill(row, "plate");
                ui.label(row.pad(1, 0), line.text, "accent".equals(line.tone) ? "cyan" : "white");
            }
        });
    }

    private static void wrap(PanelWidgets ui, List<Line> output, int width, String value, String tone) {
        ui.controls.wrap(PanelWidgets.plain(value), width, text -> output.add(new Line(text, tone, null)));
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
