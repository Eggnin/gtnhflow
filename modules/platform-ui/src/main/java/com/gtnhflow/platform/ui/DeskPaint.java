package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/** Shared workstation skin. Geometry and colour are always in the host's coordinate and token spaces. */
final class DeskPaint {
    enum Mark {
        CLOSE(0x101, 0x082, 0x044, 0x028, 0x010, 0x028, 0x044, 0x082, 0x101),
        PAUSE(0, 0x0c6, 0x0c6, 0x0c6, 0x0c6, 0x0c6, 0x0c6, 0x0c6, 0),
        FOLDER(0, 0x1c0, 0x13e, 0x102, 0x1ff, 0x101, 0x101, 0x1ff, 0),
        CHECK(0, 0, 0x001, 0x002, 0x104, 0x088, 0x050, 0x020, 0),
        ALERT(0x07c, 0x082, 0x111, 0x111, 0x111, 0x101, 0x111, 0x082, 0x07c),
        TASKS(0, 0x180, 0x1bf, 0, 0x1bf, 0, 0x1bf, 0x180, 0),
        SLIDERS(0x040, 0x1ff, 0x040, 0x004, 0x1ff, 0x004, 0x020, 0x1ff, 0x020),
        KEY(0x0e0, 0x110, 0x150, 0x110, 0x0e8, 0x004, 0x00a, 0x005, 0x002),
        SEARCH(0x078, 0x084, 0x102, 0x102, 0x102, 0x084, 0x07c, 0x002, 0x001),
        LEFT(0, 0x008, 0x010, 0x020, 0x040, 0x020, 0x010, 0x008, 0),
        RIGHT(0, 0x020, 0x010, 0x008, 0x004, 0x008, 0x010, 0x020, 0),
        GRAPH(0x038, 0x038, 0x010, 0x0fe, 0x092, 0x092, 0x1ff, 0x1ff, 0),
        SUN(0x010, 0x092, 0x038, 0x044, 0x145, 0x044, 0x038, 0x092, 0x010),
        MOON(0x018, 0x070, 0x0e0, 0x0e0, 0x1e0, 0x0f1, 0x0ff, 0x07e, 0x03c),
        EXPAND(0x1c7, 0x101, 0x101, 0, 0, 0, 0x101, 0x101, 0x1c7),
        LOCK(0x038, 0x044, 0x044, 0x0fe, 0x0fe, 0x0ee, 0x0ee, 0x0fe, 0x0fe),
        OPEN(0x00e, 0x011, 0x010, 0x0fe, 0x0fe, 0x0ee, 0x0ee, 0x0fe, 0x0fe),
        DEVICE(0x010, 0x010, 0x092, 0x092, 0x1ff, 0x1ff, 0x155, 0x1ff, 0),
        MODULE(0x010, 0x06c, 0x183, 0x145, 0x139, 0x111, 0x111, 0x092, 0x07c);

        private final int[] rows;
        Mark(int... rows) { this.rows = rows; }

        void paint(PanelWidgets ui, PanelRect r, String tone) {
            PanelRect icon = r.center(9, 9);
            for (int y = 0; y < 9; y++) {
                int row = rows[y];
                for (int x = 0; x < 9; x++) {
                    if ((row & (256 >> x)) != 0) ui.fill(new PanelRect(icon.x + x, icon.y + y, 1, 1), tone);
                }
            }
        }
    }

    private DeskPaint() {}

    static void frame(PanelWidgets ui, PanelRect r) {
        ui.fill(r.pad(2, 0), "rim");
        ui.fill(r.pad(0, 2), "rim");
        ui.fill(r.pad(1), "rim");
        PanelRect face = r.pad(1);
        ui.fill(face.pad(1, 0), "shell");
        ui.fill(face.pad(0, 1), "shell");
        ui.fill(face.top(2).pad(1, 0), "light");
        ui.fill(face.left(2).pad(0, 1), "light");
        ui.fill(face.bottom(2).pad(1, 0), "shade");
        ui.fill(face.right(2).pad(0, 1), "shade");
    }

    static void pane(PanelWidgets ui, PanelRect r) {
        ui.fill(r, "panel");
        ui.fill(r.top(1), "shade");
        ui.fill(r.left(1), "shade");
        ui.fill(r.bottom(1), "light");
        ui.fill(r.right(1), "light");
    }

    static void slot(PanelWidgets ui, PanelRect r) {
        ui.fill(r, "slot");
        ui.fill(r.left(1).above(1), "lip");
        ui.fill(r.top(1).before(1), "lip");
        ui.fill(r.bottom(1).after(1), "light");
        ui.fill(r.right(1).below(1), "light");
    }

    static void button(PanelWidgets ui, PanelRect r, String label, String action, boolean primary) {
        button(ui, r, label, action, primary, null);
    }

    static void button(PanelWidgets ui, PanelRect r, String label, String action, boolean primary, Mark mark) {
        boolean hot = action != null && ui.over(r);
        String text = action == null ? "dim" : primary ? "on" : "ink";
        String face = action == null ? "panel" : primary ? (hot ? "shine" : "accent") : hot ? "high" : "tile";
        ui.fill(r, hot ? "accent" : "rim");
        PanelRect inside = r.pad(1);
        ui.fill(inside, face);
        if (action != null && !primary) {
            ui.fill(inside.top(1), "light");
            ui.fill(inside.left(1), "light");
            ui.fill(inside.bottom(1), "shade");
            ui.fill(inside.right(1), "shade");
        }
        if (mark != null && label.isEmpty()) mark.paint(ui, r, text);
        else if (mark != null && ui.canvas.width(label) + 20 <= r.w) {
            int width = ui.canvas.width(label) + 14;
            PanelRect inner = r.center(width, r.h);
            mark.paint(ui, inner.left(10), text);
            ui.label(inner.after(14), label, text);
        } else ui.center(r.pad(3, 0), label, text);
        ui.target(r, action);
    }

    static void heading(PanelWidgets ui, PanelRect r, String title, String meta) {
        ui.fill(r, "tile");
        ui.fill(r.bottom(1), "shade");
        int pad = r.w < 165 ? 5 : 8;
        PanelRect text = r.pad(pad, 0);
        int right = Math.min(text.w / 2, ui.canvas.width(meta));
        ui.label(text.before(right == 0 ? 0 : right + 3), title, "ink");
        ui.right(text.right(right), meta, "accent");
    }

    static void pager(PanelWidgets ui, PanelRect area, int page, int pages, DeskInput input, String id,
        IntConsumer set) {
        int size = Math.min(30, (area.w - 25) / 2);
        button(ui, area.left(size), "", page > 0 ? input.bind(id + ".prev", () -> set.accept(page - 1)) : null,
            false, Mark.LEFT);
        ui.center(area.pad(size + 1, 0), (page + 1) + " / " + pages, "mid");
        button(ui, area.right(size), "", page + 1 < pages ? input.bind(id + ".next", () -> set.accept(page + 1))
            : null, false, Mark.RIGHT);
    }

    static List<String> wrap(PanelWidgets ui, int width, List<String> lines) {
        List<String> wrapped = new ArrayList<>();
        for (String text : lines) ui.controls.wrap(PanelWidgets.plain(text), Math.max(1, width), wrapped::add);
        return wrapped;
    }

    static void tooltip(PanelWidgets ui, int width, int height, int x, int y) {
        int max = Math.min(224, width - 20);
        String hint = PanelWidgets.plain(ui.hint);
        List<String> lines = wrap(ui, max, java.util.Collections.singletonList(hint));
        int w = lines.stream().mapToInt(ui.canvas::width).max().orElse(0) + 10;
        int step = ui.line + 3;
        int h = Math.min(lines.size(), 6) * step + 6;
        PanelRect tip = new PanelRect(PanelLayout.clamp(x + 9, 2, width - w - 2),
            y - h - 5 >= 2 ? y - h - 5 : Math.min(height - h - 2, y + 12), w, h);
        ui.fill(tip, "well");
        ui.border(tip, "stroke");
        for (int i = 0; i < Math.min(lines.size(), 6); i++) {
            ui.label(tip.pad(5, 3).below(i * step).top(step), lines.get(i), "ink");
        }
    }

    static void empty(PanelWidgets ui, PanelRect area, String message) {
        PanelWidgets paint = ui.within(area);
        List<String> lines = wrap(ui, area.w - 6, java.util.Collections.singletonList(message));
        int step = ui.line + 3;
        int y = Math.max(1, (area.h - step * lines.size()) / 2);
        for (String line : lines) {
            paint.center(area.below(y).top(step), line, "dim");
            y += step;
        }
    }
}
