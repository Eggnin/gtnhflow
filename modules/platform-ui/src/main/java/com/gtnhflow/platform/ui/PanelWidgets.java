package com.gtnhflow.platform.ui;

import java.util.List;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;
import com.gtnhflow.platform.ui.adapter.ControlPainter;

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
    final ControlPainter controls;
    final int line;
    private final UiThemeTokens theme;
    private final List<Target> targets;
    private final int mouseX, mouseY;
    private final PanelRect clip;
    private final PanelWidgets root;
    String hint = "";

    PanelWidgets(PanelCanvas canvas, UiThemeTokens theme, List<Target> targets, int mouseX, int mouseY) {
        this(canvas, theme, targets, mouseX, mouseY, null);
    }

    private PanelWidgets(PanelCanvas canvas, UiThemeTokens theme, List<Target> targets, int mouseX, int mouseY,
        PanelWidgets parent) {
        root = parent == null ? this : parent.root;
        this.canvas = canvas;
        controls = new ControlPainter(canvas);
        clip = canvas instanceof PanelClip ? ((PanelClip) canvas).bounds : null;
        this.theme = theme;
        this.targets = targets;
        this.mouseX = mouseX;
        this.mouseY = mouseY;
        line = canvas.lineHeight();
    }

    int color(String token) { return ConsoleThemes.resolve(theme, token); }
    void tooltip(String value) { root.hint = plain(value); }

    PanelWidgets within(PanelRect region) {
        return new PanelWidgets(new PanelClip(canvas, region), theme, targets, mouseX, mouseY, this);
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

    void label(PanelRect area, String value, String token) { text(area, value, token, 0); }
    void center(PanelRect area, String value, String token) { text(area, value, token, 1); }
    void right(PanelRect area, String value, String token) { text(area, value, token, 2); }

    private void text(PanelRect area, String value, String token, int align) {
        if (area.w <= 0 || line > area.h || value == null || value.isEmpty()) return;
        String shown = plain(value);
        if (controls.label(area, shown, color(token), align) && over(area)) root.hint = shown;
    }

    void button(PanelRect r, String title, String action) {
        button(r, title, action, "ink");
    }

    void button(PanelRect r, String title, String action, String tone) {
        String caption = plain(title);
        boolean clipped = controls.button(r, caption, color(tone), color("dim"), action != null, mouseX, mouseY, inside -> {
            boolean hot = inside && (clip == null || clip.contains(mouseX, mouseY));
            box(r, hot ? "high" : action == null ? "panel" : "tile", false);
            if (hot) border(r, "accent");
        });
        if (clipped && over(r)) root.hint = caption;
        target(r, action);
    }

    void meter(PanelRect area, int used, int capacity, String tone) {
        box(area, "well", true);
        PanelRect rail = area.pad(2);
        controls.progress(rail, used, capacity, color("well"), color(tone));
        for (int i = 1; i < 10; i++) fill(rail.after(rail.w * i / 10).left(1), "panel");
    }
}
