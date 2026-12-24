package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.List;

import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;

/** Overview composed exclusively from the supplied session snapshot. */
final class OverviewPanels {
    private final PanelWidgets ui;
    private final ConsoleModel m;
    private final ConsoleLayout l;
    private final TopologyPanel map;

    OverviewPanels(PanelWidgets ui, ConsoleModel model, ConsoleLayout layout) {
        this.ui = ui;
        m = model;
        l = layout;
        map = new TopologyPanel(ui, model);
    }

    void draw() {
        if (!l.compact) {
            nearby(l.left);
            tasks(l.bottom);
        }
        if (m.links) new TaskLinks(ui, m).draw(l.middle);
        else map.draw(l.middle);
        details(l.right);
    }

    private void nearby(PanelRect area) {
        int nav = ConsoleRenderer.firstSlot(m, UiSlotKind.NAVIGATION);
        if (nav >= 0) {
            ui.button(area.bottom(18), m.entries.get(nav).title, "entry:" + nav, "accent");
            area = area.above(20);
        }
        PanelRect title = area.top(18);
        ui.label(title, "现场索引", "ink");
        ui.right(title.after(43), m.player == null ? "Y ?" : "Y " + (m.player.y() + m.dy), "dim");
        PanelRect slots = area.below(20).above(17);
        ui.box(slots, "well", true);
        int cols = Math.max(1, (slots.w - 2) / 20);
        int rows = Math.max(1, (slots.h - 2) / 20);
        int size = Math.min((slots.w - 2) / cols, (slots.h - 2) / rows);
        PanelRect grid = slots.center(cols * size, rows * size);
        List<Cell> points = new ArrayList<>(), rest = new ArrayList<>();
        for (int z = -ConsoleModel.RADIUS; z <= ConsoleModel.RADIUS; z++) {
            for (int x = -ConsoleModel.RADIUS; x <= ConsoleModel.RADIUS; x++) {
                BlockTopologyState value = map.state(map.pos(x, z));
                if (value == BlockTopologyState.INTERACTABLE) points.add(new Cell(x, z, PanelIcon.OVERVIEW));
                if (value == BlockTopologyState.PASSABLE_NON_AIR) rest.add(new Cell(x, z, PanelIcon.SOFT));
                if (value == BlockTopologyState.SOLID) rest.add(new Cell(x, z, PanelIcon.SOLID));
            }
        }
        points.addAll(rest);
        int pageSize = rows * cols;
        int last = Math.max(0, (points.size() - 1) / pageSize);
        int page = Math.min(last, m.slicePage);
        int start = page * pageSize;
        int limit = Math.min(pageSize, points.size() - start);
        for (int i = 0; limit > 0 && i < cols * rows; i++) {
            PanelRect tile = grid.row(i / cols, rows, 0).column(i % cols, cols, 0);
            ui.box(tile, ui.over(tile) && i < limit ? "high" : "tile", true);
            if (i >= limit) continue;
            Cell cell = points.get(start + i);
            cell.icon.paint(ui, tile.pad(2));
            if (ui.over(tile)) {
                map.highlight(cell.x, cell.z);
                ui.border(tile, "accent");
                ui.hint = TopologyPanel.position(map.pos(cell.x, cell.z)) + "  "
                    + TopologyPanel.label(map.state(map.pos(cell.x, cell.z)));
            }
            ui.target(tile, "cell:" + cell.x + ":" + cell.z);
        }
        if (limit == 0) ui.center(slots, m.topology == null ? "等待快照" : "无已知方块", "ink");
        PanelRect pager = area.bottom(16);
        if (last == 0) {
            ui.label(pager, "已知方块  " + points.size(), "dim");
        } else {
            ui.button(pager.left(17), "<", page > 0 ? "slice:" + (page - 1) : null);
            ui.center(pager.pad(18, 0), (page + 1) + "/" + (last + 1), "mid");
            ui.button(pager.right(17), ">", page < last ? "slice:" + (page + 1) : null);
        }
    }

    private static final class Cell {
        final int x, z;
        final PanelIcon icon;

        Cell(int x, int z, PanelIcon icon) {
            this.x = x;
            this.z = z;
            this.icon = icon;
        }
    }

    private void tasks(PanelRect area) {
        PanelRect title = area.top(18);
        ui.label(title, "任务队列", "ink");
        ui.right(title.after(42), m.tasks.size() + "  >", "accent");
        ui.target(title, "page:TASKS");
        PanelRect rows = area.below(20);
        if (m.tasks.isEmpty()) {
            ui.box(rows, "well", true);
            ui.center(rows, "暂无活动任务", "dim");
            return;
        }
        int step = rows.h < 66 ? 21 : 32;
        for (int i = 0; i < Math.min(m.tasks.size(), rows.h / step); i++) {
            TaskSnapshot task = m.tasks.get(i);
            PanelRect item = rows.below(i * step).top(step - 2);
            ui.box(item, ui.over(item) ? "high" : "tile", true);
            PanelIcon.TASKS.paint(ui, item.left(21).pad(2));
            PanelRect text = item.after(23).before(4);
            ui.label(text.top(step == 21 ? 19 : 15), task.taskId().value(), "ink");
            if (step > 21) ui.label(text.below(15), ConsoleSelection.state(task.state()), "accent");
            ui.target(item, "task:" + i);
            if (ui.over(item)) ui.hint = task.summary();
        }
    }

    private void details(PanelRect area) {
        boolean tight = area.h < 246;
        int row = tight ? 14 : 18;
        boolean fault = !m.health.canAcceptNewActions();
        String mode = m.stopped ? "已急停" : fault ? "受限" : m.session == null ? "未连接" : "已连接";
        ui.label(area.top(row), "世界状态", "ink");
        ui.right(area.top(row).after(42), mode, m.stopped || fault ? "bad" : m.session == null ? "dim" : "ok");
        ui.label(area.below(row).top(row), "维度 " + (m.dimension == null ? "?" : m.dimension.value())
            + (m.player == null ? "" : "   Y " + m.player.y()), "mid");
        int used = 2 * row;
        if (!tight) {
            ui.label(area.below(used).top(row), map.coverage(), "dim");
            used += row;
        }
        int hud = ConsoleRenderer.firstSlot(m, UiSlotKind.STATUS_HUD);
        if (hud >= 0) {
            ConsoleSlots.Entry entry = m.entries.get(hud);
            String value = entry.title + (entry.lines.isEmpty() ? "" : "  " + entry.lines.get(0));
            ui.button(area.below(used).top(17), value, "entry:" + hud);
            used += 19;
        }
        if (l.compact) {
            PanelRect task = area.below(used + 1).top(18);
            ui.box(task, ui.over(task) ? "high" : "tile", false);
            ui.label(task.after(5), "任务队列", "ink");
            ui.right(task.right(31).before(5), Integer.toString(m.tasks.size()), "accent");
            ui.target(task, "page:TASKS");
            used += 21;
        }
        int instrument = tight ? 53 : 65;
        PanelRect evidence = area.below(used + 2).above(instrument + 3);
        if (evidence.h > 75) {
            PanelRect card = evidence.top(42);
            ui.box(card, "well", true);
            ui.label(card.pad(4).top(16), "选中  " + TopologyPanel.label(map.state(map.pos(m.dx, m.dz))), "ink");
            String point = TopologyPanel.position(map.pos(m.dx, m.dz));
            if (ui.canvas.width(point) > card.w - 8) point = point.replace(" ", "");
            ui.label(card.pad(4).bottom(16), point, "ink");
            evidence = evidence.below(46);
        }
        PanelRect header = evidence.top(19);
        ui.button(header, "待核对 " + m.restrictions.size(), "page:RESTRICTIONS",
            m.restrictions.isEmpty() ? "mid" : "warn");
        PanelRect list = evidence.below(21);
        if (m.restrictions.isEmpty()) {
            ui.center(list.top(24), "暂无未决限制", "dim");
        }
        int previewHeight = list.h >= 80 && m.links ? Math.min(list.h - 23, 92) : 0;
        if (previewHeight > 0) {
            map.thumbnail(list.bottom(previewHeight));
            list = list.above(previewHeight);
        }
        for (int i = 0; i < Math.min(list.h / 20, m.restrictions.size()); i++) {
            UnresolvedRestriction item = m.restrictions.get(i);
            PanelRect entry = list.below(i * 20).top(19);
            if (ui.over(entry)) ui.fill(entry, "high");
            PanelIcon.RESTRICTIONS.paint(ui, entry.left(17).pad(1));
            String reason = item.reasonCode();
            if (reason.equals("SYNC_TIMEOUT")) reason = "同步超时";
            if (reason.equals("MUTATION_UNRESOLVED")) reason = "变化待确认";
            ui.label(entry.after(19), reason, "warn");
            ui.target(entry, "review:" + i);
            if (ui.over(entry)) ui.hint = TopologyPanel.position(item.location());
        }
        PanelRect health = area.bottom(instrument);
        if (ui.over(health)) ui.fill(health, "high");
        ui.rule(health);
        ui.label(health.below(2).top(row), "黑匣子", "ink");
        ui.right(health.below(2).top(row).after(36), ConsolePages.healthLabel(m.health), fault ? "bad" : "ok");
        ui.meter(health.below(row + 3).top(7), m.health.queuedEvents(), m.health.queueCapacity(), fault ? "bad" : "ok");
        ui.label(health.below(row + 11).top(row), "队列 " + m.health.queuedEvents() + " / " + m.health.queueCapacity(), "mid");
        ui.label(health.bottom(12), "缺口  " + m.health.gappedEventsCount(), m.health.gappedEventsCount() > 0 ? "warn" : "dim");
        ui.target(health, "page:DIAGNOSTICS");
    }
}
