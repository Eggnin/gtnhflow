package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.ui.UiCell;
import com.gtnhflow.api.publicapi.ui.UiForm;

/** 16 pixels of artwork plus a one-pixel inset on each side. All slots are display-only. */
final class TerminalSlot {
    static final int STEP = 18;
    private static final String SYMBOLS = "0123456789KMBTPE+";
    private static final String DIGITS =
        "75557" + "26227" + "71747" + "71717" + "55711" + "74717" + "74757" + "71111" + "75757" + "75717"
        + "55655" + "57755" + "65656" + "72222" + "75744" + "74647" + "02720";

    private TerminalSlot() {}

    static void paint(PanelWidgets ui, PanelRect r, UiForm.Row row) {
        DeskPaint.slot(ui, r);
        if (row == null) return;
        if (row.icon().isPresent()) ui.item(r.pad(1), row.icon().get());
        if (row.selected) ui.border(r, "accent");
        if (ui.over(r)) {
            ui.fill(r.pad(1), "hover");
            String title = row.icon().map(ui.canvas::itemLabel).orElse(row.title);
            ui.tooltip(title + " × " + row.value + "    " + row.detail + (row.title.equals(title) ? "" : "    " + row.title));
        }
        amount(ui, r.pad(1), row.value);
    }

    static void amount(PanelWidgets ui, PanelRect r, String value) {
        if ("1".equals(value) || value.isEmpty() || r.w < 8 || r.h < 6) return;
        String text = value;
        if (text.length() > 4) {
            int unit = Math.min(6, (text.length() - 1) / 3);
            text = text.substring(0, text.length() - 3 * unit) + " KMBTPE".charAt(unit);
        }
        if (text.length() * 4 > r.w) return;
        int start = r.right() - text.length() * 4;
        for (int shift = 1; shift >= 0; shift--) {
            for (int i = 0; i < text.length(); i++) {
                int digit = SYMBOLS.indexOf(text.charAt(i));
                if (digit < 0) continue;
                for (int y = 0; y < 5; y++) {
                    int row = DIGITS.charAt(digit * 5 + y) - '0';
                    for (int x = 0; x < 3; x++) if ((row & (4 >> x)) != 0) {
                        ui.fill(new PanelRect(start + i * 4 + x + shift, r.end() - 6 + y + shift, 1, 1),
                            shift == 0 ? "countInk" : "countShadow");
                    }
                }
            }
        }
    }

    static void node(PanelWidgets ui, PanelRect box, UiCell cell, boolean root, boolean marked,
        boolean folded, boolean fullyVisible) {
        SlotSnapshot slot = cell.slot().orElse(null);
        ItemKey key = slot == null ? null : slot.itemKey().orElse(null);
        String title = key == null ? cell.label() : ui.canvas.itemLabel(key);
        boolean hot = ui.over(box);
        ui.fill(box, hot ? "high" : root ? "selected" : "panel");
        ui.border(box, marked ? "bad" : root || hot ? "accent" : "edge");
        if (folded) ui.fill(box.right(3), "warn");
        if (hot) ui.tooltip(title + (key == null ? "" : " × " + slot.count() + "    " + key)
            + (folded ? "    右键展开" : ""));
        if (box.w < 12 || box.h < 10) return;
        if (box.w < 55 || box.h < 23) {
            if (key != null) ui.item(box.pad(1), key);
            return;
        }
        if (key == null) ui.center(box.pad(2, 0), title, "ink");
        else {
            PanelRect icon = box.after(3).left(18).center(18, 18);
            DeskPaint.slot(ui, icon);
            ui.item(icon.pad(1), key);
            PanelRect label = box.after(24).before(3);
            ui.label(label.top(box.h / 2), title, "ink");
            ui.label(label.bottom(box.h / 2), "× " + slot.count(), marked ? "bad" : "mid");
        }
        if (fullyVisible && cell.dropId().isPresent()) ui.itemTarget(box, null, cell.dropId().get());
    }
}
