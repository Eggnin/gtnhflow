package com.gtnhflow.platform.ui;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.platform.ui.ConsoleModel.Page;

/** One input surface per screen. The side tabs, controls and page share the same scaled bounds. */
public final class ConsoleRenderer {
    private final PluginLayout content = new PluginLayout();
    private final PanelInput input = new PanelInput();
    private final PanelDrag drag = new PanelDrag();

    public String hit(int x, int y) { return input.click(x, y); }

    Optional<PanelInput.Drop> drop(ConsoleModel model, int x, int y, Supplier<Optional<ItemKey>> source) {
        return drag.active() ? Optional.empty() : input.drop(model, x, y, source);
    }

    boolean acceptsDrops() { return !drag.active() && input.acceptsDrops(); }

    PanelDrag drag() { return drag; }

    TreeViewport tree() { return content.visibleTree(); }

    public void draw(PanelCanvas canvas, ConsoleModel model, int width, int height, int mouseX, int mouseY) {
        List<PanelWidgets.Target> targets = input.begin();
        content.begin(model);
        boolean modal = !model.confirm.isEmpty();
        PanelWidgets ui = new PanelWidgets(canvas, model.theme, targets, modal ? -1 : mouseX, modal ? -1 : mouseY);
        canvas.fill(0, 0, width, height, 0x99000000);
        ConsoleLayout layout = drag.layout(model, width, height);
        ui.fill(new PanelRect(layout.shell.x, layout.shell.y + 3, layout.shell.w,
            Math.min(layout.shell.h, height - layout.shell.y - 3)), "shadow");
        ui.box(layout.shell, "shell", false);
        navigation(ui, model, layout);
        PanelWidgets page = ui.within(layout.page);
        ConsolePages pages = new ConsolePages(page, model);
        switch (model.page) {
            case OVERVIEW:
                new OverviewPanels(page, model, layout).draw();
                break;
            case STORAGE: new StoragePanel(page, model).draw(layout.page); break;
            case DEVICES: new DevicePanel(page, model).draw(layout.page); break;
            case SETTINGS: pages.settings(layout.page); break;
            case DIAGNOSTICS: pages.diagnostics(layout.page); break;
            default: new ConsoleSelection(page, model, content).draw(layout.page);
        }
        if (!page.hint.isEmpty()) ui.hint = page.hint;
        if (!model.layout.locked) {
            if (model.page == Page.OVERVIEW) {
                if (!layout.compact) {
                    handle(ui, layout, "left", "调整左栏宽度");
                    handle(ui, layout, "lower", "调整任务区高度");
                }
                handle(ui, layout, "right", "调整详情宽度");
            }
            if (!model.layout.filled && (width > 330 || model.acceptsItems())) {
                handle(ui, layout, "west", "调整左侧留位");
                handle(ui, layout, "east", "调整右侧留位");
            }
        }
        if (modal) {
            targets.clear();
            ui = new PanelWidgets(canvas, model.theme, targets, mouseX, mouseY);
            PanelRect veil = layout.shell.above(layout.footer.h + 3);
            canvas.fill(veil.x, veil.y, veil.w, veil.h, 0xb0000000);
            ConsoleSelection.dialog(ui, model, veil);
        }
        tools(ui, model, layout, modal);
        footer(ui, model, layout, modal);
        input.publish(model);
    }

    private void handle(PanelWidgets ui, ConsoleLayout layout, String side, String hint) {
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

    private void tools(PanelWidgets ui, ConsoleModel m, ConsoleLayout l, boolean modal) {
        PanelRect rack = l.tools;
        ui.box(rack, "shell", false);
        PanelRect pause = rack.pad(3).top(l.key);
        ui.box(pause, ui.over(pause) ? "bad" : "red", false);
        PanelIcon.PAUSE.paint(ui, pause.above(10).pad(1, 0));
        ui.center(pause.bottom(12).above(2), "暂停", "white");
        if (ui.over(pause)) ui.hint = "暂停全部任务  Esc";
        ui.target(pause, "pauseAll");
        PanelRect check = tabAt(rack, l.key, 1);
        boolean hasPending = !m.restrictions.isEmpty();
        ui.icon(check, hasPending ? PanelIcon.RESTRICTIONS : PanelIcon.SAFE,
            modal ? null : "page:RESTRICTIONS", "待核对资源  " + m.restrictions.size(), m.page == Page.RESTRICTIONS);
        if (hasPending) badge(ui, check, m.restrictions.size());
        ui.button(tabAt(rack, l.key, 2), "X", modal ? "back" : "close");
    }

    private static PanelRect tabAt(PanelRect rail, int size, int index) {
        return rail.pad(3).below(index * (size + 3)).top(size);
    }

    private void badge(PanelWidgets ui, PanelRect cell, int count) {
        PanelRect number = cell.bottom(10).right(Math.min(cell.w, count > 9 ? 15 : 9));
        ui.fill(number, "plate");
        ui.center(number, count > 99 ? "!" : Integer.toString(count), "white");
    }

    private void navigation(PanelWidgets ui, ConsoleModel m, ConsoleLayout layout) {
        PanelRect rail = layout.navigation;
        ui.box(rail, "shell", false);
        for (ConsoleTab tab : ConsoleTab.values()) {
            PanelRect cell = tabAt(rail, layout.key, tab.ordinal());
            boolean active = tab.page == m.page;
            ui.box(cell, active || ui.over(cell) ? "high" : "tile", false);
            if (active || ui.over(cell)) ui.border(cell.pad(1), "accent");
            int pixels = cell.w >= 24 && cell.w <= 28 ? 20 : cell.w - 2 * Math.max(2, cell.w / 10);
            tab.icon.paint(ui, cell.center(pixels, pixels));
            if (tab == ConsoleTab.QUEUE && !m.tasks.isEmpty()) badge(ui, cell, m.tasks.size());
            if (ui.over(cell)) ui.hint = tab.help(m) + "   Tab 切页";
            ui.target(cell, "page:" + tab.page.name());
        }
    }

    static int firstSlot(ConsoleModel model, UiSlotKind kind) {
        for (int i = 0; i < model.entries.size(); i++) {
            if (model.entries.get(i).kind == kind) return i;
        }
        return -1;
    }

    private void footer(PanelWidgets ui, ConsoleModel m, ConsoleLayout l, boolean modal) {
        PanelRect bar = l.footer;
        if (!modal) {
            int size = bar.h;
            ui.icon(bar.right(size), m.layout.locked ? PanelIcon.LOCK : PanelIcon.UNLOCK, "lock",
                m.layout.locked ? "解锁布局" : "锁定布局", m.layout.locked);
            bar = bar.before(size + 2);
            ui.icon(bar.right(size), PanelIcon.FILL, m.layout.locked ? null : "fill",
                m.layout.locked ? "布局已锁定" : m.layout.filled ? "还原窗口" : "铺满窗口", m.layout.filled);
            bar = bar.before(size + 2);
            bar = utility(ui, bar, "设置", Page.SETTINGS, m);
            bar = utility(ui, bar, "诊断", Page.DIAGNOSTICS, m);
            boolean roomy = bar.w >= 192;
            PanelRect logButton = bar.right(roomy ? 68 : 49);
            ui.button(logButton, roomy ? "" : "本地日志", "logs", "mid");
            if (roomy) {
                PanelIcon.LOGS.paint(ui, logButton.left(21).pad(2));
                ui.label(logButton.after(22), "本地日志", "ink");
            }
            bar = bar.before(logButton.w + 3);
            if (m.stopped) {
                ui.button(bar.right(49), "复位急停", "reset", "warn");
                bar = bar.before(52);
            }
            int quick = firstSlot(m, UiSlotKind.QUICK_TOOLBAR);
            if (quick >= 0 && bar.w > 53) {
                ui.button(bar.right(50), m.entries.get(quick).title, "entry:" + quick);
                bar = bar.before(53);
            }
        }
        String message = ui.hint.isEmpty() ? m.message : ui.hint;
        if (!message.isEmpty()) {
            ui.label(bar, message, "accent");
        } else if (modal) {
            ui.label(bar, "Esc 暂停并返回", "mid");
        } else {
            boolean fault = !m.health.canAcceptNewActions();
            String note = m.stopped ? "已急停" : fault ? "诊断异常" : m.session == null ? "未连接" : "已就绪";
            String tone = fault || m.stopped ? "bad" : m.session == null ? "warn" : "ok";
            if (bar.w >= 110) {
                ui.label(bar.left(60), "GTNH Flow", "ink");
                bar = bar.after(63);
            }
            ui.fill(bar.left(6).center(5, 5), tone);
            ui.label(bar.after(10), note, tone);
            if (bar.w > 122 && m.dimension != null) {
                ui.right(bar.after(60), "D " + m.dimension.value() + "   T " + m.tick, "dim");
            }
        }
    }

    private PanelRect utility(PanelWidgets ui, PanelRect bar, String name, Page page, ConsoleModel m) {
        PanelRect button = bar.right(bar.w > 270 ? 49 : 29);
        boolean active = m.page == page;
        ui.button(button, button.w >= 48 ? "" : name, "page:" + page.name(),
            active ? "accent" : "mid");
        if (active) ui.border(button, "accent");
        if (page == Page.DIAGNOSTICS && (!m.health.canAcceptNewActions() || m.health.gappedEventsCount() > 0)) {
            ui.border(button, m.health.canAcceptNewActions() ? "warn" : "bad");
        }
        if (button.w >= 48) {
            PanelIcon.valueOf(page.name()).paint(ui, button.left(22).pad(2));
            ui.label(button.after(23), name, "ink");
        }
        if (ui.over(button)) ui.hint = name;
        return bar.before(button.w + 2);
    }
}
