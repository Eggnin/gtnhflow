package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/** The per-paint command table is private to the host. Plugin identifiers are never interpreted as shell actions. */
final class DeskInput {
    private static final class Wheel {
        final PanelRect area;
        final IntConsumer step;
        Wheel(PanelRect area, IntConsumer step) { this.area = area; this.step = step; }
    }

    private final Map<String, Runnable> commands = new LinkedHashMap<>();
    private final List<Wheel> scrolling = new ArrayList<>();
    private final List<PanelWidgets.Target> order = new ArrayList<>();
    private String focus;
    private boolean keyboard;

    void begin() {
        commands.clear();
        scrolling.clear();
        order.clear();
    }

    void reset() {
        begin();
        focus = null;
        keyboard = false;
    }

    String bind(String id, Runnable command) {
        if (commands.put(id, command) != null) throw new IllegalArgumentException("Duplicate control " + id);
        return id;
    }

    void wheel(PanelRect area, IntConsumer step) { scrolling.add(new Wheel(area, step)); }

    boolean scroll(int x, int y, boolean up) {
        for (int i = scrolling.size() - 1; i >= 0; i--) {
            Wheel wheel = scrolling.get(i);
            if (wheel.area.contains(x, y)) {
                wheel.step.accept(up ? -1 : 1);
                return true;
            }
        }
        return false;
    }

    void finish(PanelWidgets ui, List<PanelWidgets.Target> targets) {
        boolean found = false;
        for (PanelWidgets.Target target : targets) {
            if (target.action == null || target.action.startsWith("drag:")) continue;
            order.add(target);
            if (target.action.equals(focus)) {
                found = true;
                if (keyboard) {
                    ui.border(target.bounds, "ink");
                    ui.border(target.bounds.pad(1), "accent");
                }
            }
        }
        if (!found) focus = null;
    }

    void moveFocus(int delta) {
        keyboard = true;
        if (order.isEmpty()) return;
        int index = delta < 0 ? 0 : -1;
        for (int i = 0; i < order.size(); i++) {
            if (order.get(i).action.equals(focus)) { index = i; break; }
        }
        focus = order.get(Math.floorMod(index + delta, order.size())).action;
    }

    void focusHint(PanelWidgets ui) {
        if (!keyboard || focus == null || !ui.hint.isEmpty()) return;
        switch (focus) {
            case "logs": ui.tooltip("打开本地日志"); break;
            case "light": ui.tooltip("切换黑白外观"); break;
            case "settings": ui.tooltip("界面设置"); break;
            case "fill": ui.tooltip("切换两侧留位"); break;
            case "lock": ui.tooltip("切换布局锁定"); break;
            case "close": ui.tooltip("返回游戏"); break;
            case "search": ui.tooltip("搜索"); break;
            default: break;
        }
    }

    String focus() { return focus; }

    void select(String id, boolean keyboard) {
        focus = id;
        this.keyboard = keyboard;
    }

    boolean run(String action) {
        Runnable callback = commands.get(action);
        if (callback == null) return false;
        callback.run();
        return true;
    }
}
