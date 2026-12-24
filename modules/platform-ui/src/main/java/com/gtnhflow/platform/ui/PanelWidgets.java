package com.gtnhflow.platform.ui;

import java.util.List;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;

/** Stateless primitives except for the current frame's pointer targets and hover hint. */
final class PanelWidgets {
    static final class Target {
        final PanelRect bounds;
        final String action;
        final String dropId;

        Target(PanelRect bounds, String action, String dropId) {
            this.bounds = bounds;
            this.action = action;
            this.dropId = dropId;
        }
    }

    final PanelCanvas canvas;
    final int line;
    private final UiThemeTokens theme;
    private final List<Target> targets;
    private final int mouseX, mouseY;
    private final PanelRect clip;
    String hint = "";

    PanelWidgets(PanelCanvas canvas, UiThemeTokens theme, List<Target> targets, int mouseX, int mouseY) {
        this.canvas = canvas;
        clip = canvas instanceof PanelClip ? ((PanelClip) canvas).bounds : null;
        this.theme = theme;
        this.targets = targets;
        this.mouseX = mouseX;
        this.mouseY = mouseY;
        line = canvas.lineHeight();
    }

    int color(String token) { return ConsoleThemes.resolve(theme, token); }

    PanelWidgets within(PanelRect region) {
        return new PanelWidgets(new PanelClip(canvas, region), theme, targets, mouseX, mouseY);
    }

    boolean over(PanelRect r) {
        return (clip == null || clip.contains(mouseX, mouseY)) && r.contains(mouseX, mouseY);
    }

    void item(PanelRect area, ItemKey key) {
        int size = Math.min(area.w, area.h);
        PanelRect square = area.center(size, size);
        if (size > 0 && !canvas.item(key, square.x, square.y, size)) PanelIcon.SOLID.paint(this, square);
    }

    void target(PanelRect r, String action) {
        if (action != null) register(r, action, null);
    }

    /** The drop ID is not an action. A page must opt in to this target explicitly. */
    void itemTarget(PanelRect r, String action, String dropId) {
        if (dropId == null || dropId.trim().isEmpty()) throw new IllegalArgumentException("Missing drop ID");
        register(r, action, dropId);
    }

    private void register(PanelRect r, String action, String dropId) {
        if (clip != null) r = r.intersect(clip);
        if (!r.empty()) targets.add(new Target(r, action, dropId));
    }

    void drawColor(PanelRect r, int argb) {
        if (r.w > 0 && r.h > 0) canvas.fill(r.x, r.y, r.w, r.h, argb);
    }

    void fill(PanelRect r, String token) {
        drawColor(r, color(token));
    }

    void border(PanelRect r, String token) {
        int stroke = theme.borderWidthPx();
        fill(r.top(stroke), token);
        fill(r.left(stroke), token);
        fill(r.bottom(stroke), token);
        fill(r.right(stroke), token);
    }

    void box(PanelRect r, String token, boolean inset) {
        if (r.w < 3 || r.h < 3) {
            fill(r, token);
            return;
        }
        if (!inset) fill(r, "rim");
        PanelRect face = inset ? r : r.pad(1);
        fill(face, token);
        int bevel = !inset && face.h >= 23 ? 2 : 1;
        fill(face.top(bevel), inset ? "shade" : "light");
        fill(face.left(bevel), inset ? "shade" : "light");
        fill(face.bottom(bevel), inset ? "light" : "shade");
        fill(face.right(bevel), inset ? "light" : "shade");
    }

    void icon(PanelRect area, PanelIcon icon, String action, String help, boolean active) {
        boolean hot = action != null && over(area);
        box(area, hot || active ? "high" : "tile", false);
        if (hot || active) border(area.pad(1), "accent");
        icon.paint(this, area.pad(2));
        if (over(area)) hint = help;
        target(area, action);
    }

    void rule(PanelRect area) {
        fill(area.top(1), "edge");
        fill(area.below(1).top(1), "light");
    }

    // Do not let a plugin string alter the colour/width of subsequent text via game formatting codes.
    static String plain(String text) {
        return text.replace('\u00a7', '?').replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
    }

    int lineEnd(String value, int start, int width) {
        int end = start;
        while (end < value.length()) {
            int next = value.offsetByCodePoints(end, 1);
            if (canvas.width(value.substring(start, next)) > width) break;
            end = next;
        }
        return end;
    }

    void label(PanelRect area, String value, String token) { text(area, value, token, 0); }
    void center(PanelRect area, String value, String token) { text(area, value, token, 1); }
    void right(PanelRect area, String value, String token) { text(area, value, token, 2); }

    private void text(PanelRect area, String value, String token, int align) {
        if (area.w <= 0 || line > area.h || value == null || value.isEmpty()) return;
        String shown = plain(value);
        int size = canvas.width(shown);
        if (size > area.w) {
            String tail = "...";
            int room = area.w - canvas.width(tail);
            if (room < 0) return;
            shown = shown.substring(0, lineEnd(shown, 0, room)) + tail;
            size = canvas.width(shown);
            if (over(area)) hint = plain(value);
        }
        if (size <= area.w) {
            canvas.text(shown, area.x + (area.w - size) * align / 2, area.y + (area.h - line) / 2, color(token));
        }
    }

    void button(PanelRect r, String title, String action) {
        button(r, title, action, "ink");
    }

    void button(PanelRect r, String title, String action, String tone) {
        boolean hot = action != null && over(r);
        box(r, hot ? "high" : action == null ? "panel" : "tile", false);
        if (hot) border(r, "accent");
        center(r.pad(3, 0), title, action == null ? "dim" : tone);
        target(r, action);
    }

    void meter(PanelRect area, int used, int capacity, String tone) {
        box(area, "well", true);
        PanelRect rail = area.pad(2);
        int pixels = capacity <= 0 ? 0 : (int) Math.ceil(rail.w * (double) Math.min(capacity, Math.max(0, used)) / capacity);
        fill(rail.left(pixels), tone);
        for (int i = 1; i < 10; i++) fill(rail.after(rail.w * i / 10).left(1), "panel");
    }
}
