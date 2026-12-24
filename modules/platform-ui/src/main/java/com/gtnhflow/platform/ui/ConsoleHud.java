package com.gtnhflow.platform.ui;

import java.util.Collections;

import com.gtnhflow.api.publicapi.task.TaskSnapshot;

/** Single-line status in the upper left. Idle sessions are quiet by default. */
final class ConsoleHud {
    private ConsoleHud() {}

    static String label(ConsoleModel model) {
        if (model.session == null) return null;
        int active = 0;
        for (TaskSnapshot task : model.tasks) {
            if (!task.state().isTerminal()) active++;
        }
        boolean warning = model.health == null || !model.health.canAcceptNewActions();
        if (active == 0 && model.restrictions.isEmpty() && !model.stopped && !warning && !model.hudEnabled) {
            return null;
        }
        StringBuilder text = new StringBuilder("GTNH Flow");
        if (model.stopped) text.append("  已急停");
        if (warning) text.append("  诊断异常");
        if (!model.restrictions.isEmpty()) text.append("  待核对 ").append(model.restrictions.size());
        if (active > 0) text.append("  任务 ").append(active);
        else if (model.restrictions.isEmpty() && !warning && !model.stopped) text.append("  空闲");
        return text.toString();
    }

    static void draw(PanelCanvas canvas, ConsoleModel model, int width, int height, String label) {
        PanelWidgets widgets = new PanelWidgets(canvas, model.theme, Collections.emptyList(), -1, -1);
        int pad = Math.max(3, model.theme.spacingUnitPx() / 2);
        int barHeight = canvas.lineHeight() + pad * 2;
        if (height < barHeight + pad || width < 6 * pad) return;
        PanelRect bar = new PanelRect(pad, pad, Math.min(width - pad * 2, canvas.width(label) + pad * 4), barHeight);
        boolean alert = model.stopped || model.health == null || !model.health.canAcceptNewActions();
        widgets.box(bar, "panel", false);
        widgets.fill(bar.left(2), alert ? "bad" : model.restrictions.isEmpty() ? "accent" : "warn");
        widgets.center(bar, label, "ink");
    }
}
