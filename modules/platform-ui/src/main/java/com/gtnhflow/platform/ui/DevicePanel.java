package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.model.BlockPos3;

/** Nearby interaction points in distance order. No type, binding or operating state is inferred. */
final class DevicePanel {
    private final PanelWidgets ui;
    private final ConsoleModel m;

    DevicePanel(PanelWidgets ui, ConsoleModel model) {
        this.ui = ui;
        m = model;
    }

    void draw(PanelRect panel) {
        ui.box(panel, "panel", false);
        PanelRect body = ConsoleSelection.header(ui, panel, PanelIcon.DEVICE, ConsoleTab.DEVICES.title,
            m.index, m.devices.size());
        PanelRect head = body.top(20);
        ui.label(head.left(90), "附近交互点", "mid");
        boolean partial = m.topology != null
            && (m.topology.degradedPartial() || !m.topology.unloadedBoundaryCells().isEmpty());
        if (m.topology != null) {
            ui.right(head.after(91), (partial ? "部分采样" : "客户端快照") + "  T " + m.topology.stamp().clientTick(),
                partial ? "warn" : "dim");
        }
        PanelRect list = body.below(21).above(23);
        ui.box(list, "screen", true);
        if (m.devices.isEmpty()) {
            ui.center(list, m.topology == null ? "暂无现场快照" : "快照中未发现交互点", "pale");
        } else {
            PanelRect rows = list.pad(4);
            int visible = Math.max(1, rows.h / 24);
            int start = Math.min(Math.max(0, m.index - visible / 2), Math.max(0, m.devices.size() - visible));
            for (int i = start; i < Math.min(m.devices.size(), start + visible); i++) {
                BlockPos3 p = m.devices.get(i);
                PanelRect row = rows.below((i - start) * 24).top(22);
                boolean selected = i == m.index;
                if (selected || ui.over(row)) ui.fill(row, "plate");
                if (selected) ui.fill(row.left(2), "cyan");
                PanelIcon.DEVICE.paint(ui, row.after(4).left(20));
                ui.label(row.after(29).before(55), p.toString(), selected ? "white" : "pale");
                ui.right(row.right(54).before(4), Math.round(Math.sqrt(p.distanceSquaredTo(m.player))) + " 格", "cyan");
                if (ui.over(row)) ui.hint = p.toString();
                ui.target(row, "select:" + i);
            }
        }
        ui.label(body.bottom(20), "仅显示位置，设备类型和绑定关系待确认。", "dim");
    }
}
