package com.gtnhflow.platform.ui;

import java.util.Collections;

import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;

/** Single-line status in the upper left. Idle sessions are quiet by default. */
final class ConsoleHud {
    private ConsoleHud() {}

    static String label(ConsoleModel model) {
        if (model.session == null) return null;
        int active = 0, paused = 0;
        for (TaskSnapshot task : model.tasks) {
            if (!task.state().isTerminal()) active++;
            if (task.state() == TaskState.PAUSED) paused++;
        }
        boolean warning = model.health == null || !model.health.canAcceptNewActions();
        boolean gap = model.health != null && model.health.gappedEventsCount() > 0;
        if (!gap && active == 0 && model.restrictions.isEmpty() && !model.stopped && !warning && !model.hudEnabled) {
            return null;
        }
        StringBuilder text = new StringBuilder("GTNH Flow");
        if (model.stopped) text.append("  已急停");
        if (warning) text.append("  诊断异常");
        if (gap) text.append("  日志缺口 ").append(model.health.gappedEventsCount());
        if (!model.restrictions.isEmpty()) text.append("  待核对 ").append(model.restrictions.size());
        if (active > 0) text.append("  任务 ").append(active);
        else if (!gap && model.restrictions.isEmpty() && !warning && !model.stopped) text.append("  空闲");
        if (paused > 0) text.append("  已暂停 ").append(paused);
        return text.toString();
    }

    static void draw(PanelCanvas canvas, ConsoleModel model, int width, int height, String label) {
        PanelWidgets widgets = new PanelWidgets(canvas, model.theme, Collections.emptyList(), -1, -1);
        int pad = Math.max(3, model.theme.spacingUnitPx() / 2);
        int barHeight = canvas.lineHeight() + pad * 2;
        if (height < barHeight + pad || width < 6 * pad) return;
        PanelRect bar = new PanelRect(pad, pad, Math.min(width - pad * 2, canvas.width(label) + pad * 4), barHeight);
        boolean alert = model.stopped || model.health == null || !model.health.canAcceptNewActions();
        widgets.box(bar, "shell", false);
        boolean warn = !model.restrictions.isEmpty() || model.health != null && model.health.gappedEventsCount() > 0;
        widgets.fill(bar.left(2), alert ? "bad" : warn ? "warn" : "accent");
        widgets.center(bar, label, "ink");
    }
}
