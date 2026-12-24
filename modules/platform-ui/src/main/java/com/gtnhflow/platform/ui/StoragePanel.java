package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;

/** A read-only view of one source at a time. Never combine counts across endpoints. */
final class StoragePanel {
    private final PanelWidgets ui;
    private final ConsoleModel m;

    StoragePanel(PanelWidgets ui, ConsoleModel model) {
        this.ui = ui;
        m = model;
    }

    void summary(PanelRect area) {
        PanelRect head = area.top(18);
        ui.label(head.before(36), ConsoleTab.STORAGE.title, "ink");
        ui.right(head.right(36), m.inventories.size() + "  >", "accent");
        ui.target(head, "page:STORAGE");
        PanelRect slots = area.below(20).above(17);
        ui.box(slots, "well", true);
        int cols = Math.max(1, (slots.w - 2) / 20);
        int rows = Math.max(1, (slots.h - 2) / 20);
        int size = Math.min((slots.w - 2) / cols, (slots.h - 2) / rows);
        PanelRect grid = slots.center(cols * size, rows * size);
        ContainerInventorySnapshot source = m.inventories.isEmpty() ? null : m.inventories.get(0);
        for (int i = 0; i < rows * cols; i++) {
            PanelRect tile = grid.row(i / cols, rows, 0).column(i % cols, cols, 0);
            ui.box(tile, ui.over(tile) ? "high" : "tile", true);
            if (source == null || i >= size(source)) continue;
            Entry entry = new Entry(source, i);
            if (entry.presence == SlotPresence.UNKNOWN) ui.center(tile, "?", "dim");
            else if (entry.presence != SlotPresence.EMPTY) {
                entry.paint(ui, tile.pad(2));
                String qty = entry.quantity.length() > 3 ? "..." : entry.quantity;
                PanelRect number = tile.pad(1).bottom(10).right(Math.min(tile.w - 2, ui.canvas.width(qty) + 2));
                ui.fill(number, "plate");
                ui.center(number, qty, "white");
            }
            if (ui.over(tile)) {
                ui.border(tile, "accent");
                ui.hint = origin(source) + "  " + entry.name + "  " + entry.amount();
            }
        }
        ui.label(area.bottom(16), source == null ? "暂无可见快照" : origin(source), "dim");
        ui.target(area.below(20), "page:STORAGE");
    }

    void draw(PanelRect panel) {
        ui.box(panel, "panel", false);
        PanelRect body = ConsoleSelection.header(ui, panel, PanelIcon.STORAGE, ConsoleTab.STORAGE.title,
            m.index, m.inventories.size());
        if (m.inventories.isEmpty()) {
            ui.box(body, "screen", true);
            PanelRect center = body.center(body.w, 70);
            PanelIcon.STORAGE.paint(ui, center.top(28));
            ui.center(center.below(30).top(20), "暂无可见的仓库快照", "white");
            ui.center(center.below(50), "这里只列出已获查看权限的记录。", "pale");
            return;
        }
        ContainerInventorySnapshot source = m.inventories.get(m.index);
        PanelRect head = body.top(20);
        ui.label(head.before(123), source.targetRef().position().toString(), "ink");
        ui.right(head.right(122), origin(source) + "  T " + source.stamp().clientTick(), "mid");
        PanelRect window = body.below(21).above(24);
        ui.box(window, "screen", true);
        PanelRect list = window.pad(4);
        int cols = Math.max(1, list.w / 200);
        int rows = Math.max(1, list.h / 22);
        int capacity = cols * rows;
        int count = size(source);
        int last = Math.max(0, (count - 1) / capacity);
        int page = Math.min(m.detailPage, last);
        if (count == 0) ui.center(window, "此快照未提供条目", "pale");
        for (int i = 0; i < Math.min(capacity, count - page * capacity); i++) {
            Entry entry = new Entry(source, page * capacity + i);
            PanelRect row = list.column(i % cols, cols, 4).below(i / cols * 22).top(20);
            ui.fill(row, ui.over(row) ? "mesh" : "plate");
            if (entry.presence == SlotPresence.OCCUPIED || entry.presence == SlotPresence.ZERO_QUANTITY) {
                entry.paint(ui, row.left(20).pad(2));
            }
            int amountWidth = Math.min(row.w - 51, ui.canvas.width(entry.amount()) + 5);
            ui.label(row.after(23).before(amountWidth), entry.name, "white");
            ui.right(row.right(amountWidth).before(3), entry.amount(), "cyan");
            if (ui.over(row)) ui.hint = entry.name + "  " + entry.amount();
        }
        PanelRect foot = body.bottom(20);
        ui.label(foot.before(108), source.slotOrderTrusted() ? "采样时的槽位顺序" : "仅展示，槽序未核实", "dim");
        if (last > 0) {
            ui.button(foot.before(82).right(22), "<", page > 0 ? "detail:" + (page - 1) : null);
            ui.center(foot.before(22).right(60), (page + 1) + "/" + (last + 1), "mid");
            ui.button(foot.right(22), ">", page < last ? "detail:" + (page + 1) : null);
        }
    }

    private static String origin(ContainerInventorySnapshot source) {
        TelemetrySource type = source.stamp().telemetrySource();
        switch (type) {
            case HOLO_CACHE: return "缓存估算";
            case CONTAINER_SYNC: return "窗口快照";
            case CLIENT_WORLD: return "客户端快照";
            case WAILA_TELEMETRY: return "设备上报";
            default: return "来源未知";
        }
    }

    private static int size(ContainerInventorySnapshot source) {
        return source.itemSlots().size() + source.fluidSlots().size();
    }

    private static final class Entry {
        final PanelIcon icon;
        final ItemKey item;
        final SlotPresence presence;
        final String name, quantity;

        void paint(PanelWidgets ui, PanelRect bounds) {
            if (item == null) icon.paint(ui, bounds);
            else ui.item(bounds, item);
        }

        Entry(ContainerInventorySnapshot source, int index) {
            String key;
            if (index < source.itemSlots().size()) {
                SlotSnapshot slot = source.itemSlots().get(index);
                presence = slot.presence();
                item = slot.itemKey().orElse(null);
                icon = PanelIcon.SOLID;
                quantity = Long.toString(slot.count());
                key = slot.itemKey().map(Object::toString).orElse("");
            } else {
                FluidSlotSnapshot tank = source.fluidSlots().get(index - source.itemSlots().size());
                presence = tank.presence();
                item = null;
                icon = PanelIcon.FLUID;
                quantity = Long.toString(tank.amountMb());
                key = tank.fluidKey().map(Object::toString).orElse("");
            }
            name = presence == SlotPresence.UNKNOWN ? "未知" : presence == SlotPresence.EMPTY ? "空" : key;
        }

        String amount() {
            if (presence == SlotPresence.EMPTY || presence == SlotPresence.UNKNOWN) return "";
            return icon == PanelIcon.FLUID ? quantity + " mB" : "×" + quantity;
        }
    }
}
