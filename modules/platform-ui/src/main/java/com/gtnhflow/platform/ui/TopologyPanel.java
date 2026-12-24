package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;

/** One horizontal slice of the published client snapshot. Unknown space stays visibly unknown. */
final class TopologyPanel {
    private static final int R = ConsoleModel.RADIUS;
    private static final int SIDE = 2 * R + 1;
    private final PanelWidgets ui;
    private final ConsoleModel m;
    private final SparseTopologySnapshot snapshot;

    TopologyPanel(PanelWidgets ui, ConsoleModel model) {
        this.ui = ui;
        m = model;
        SnapshotStamp stamp = m.topology == null ? null : m.topology.stamp();
        snapshot = stamp != null && stamp.sessionId().equals(m.session) && stamp.dimensionId().equals(m.dimension)
            ? m.topology : null;
    }

    BlockTopologyState state(BlockPos3 p) {
        if (p == null || snapshot == null) return null;
        BlockPos3 min = snapshot.minBound(), max = snapshot.maxBound();
        if (p.x() < min.x() || p.x() > max.x() || p.y() < min.y() || p.y() > max.y()
            || p.z() < min.z() || p.z() > max.z()) return null;
        BlockTopologyState value = snapshot.stateAt(p);
        return value == BlockTopologyState.AIR && snapshot.degradedPartial() ? null : value;
    }

    static String position(BlockPos3 p) {
        return p == null ? "坐标未知" : "X " + p.x() + "  Y " + p.y() + "  Z " + p.z();
    }

    private static String label(BlockTopologyState state) {
        if (state == null) return "未知";
        switch (state) {
            case SOLID: return "实心";
            case INTERACTABLE: return "可交互";
            case AIR: return "空气";
            case PASSABLE_NON_AIR: return "可穿过";
            default: return "未加载";
        }
    }

    private static String color(BlockTopologyState state) {
        if (state == null) return "edge";
        switch (state) {
            case SOLID: return "steel";
            case INTERACTABLE: return "info";
            case AIR: return "well";
            case PASSABLE_NON_AIR: return "ok";
            default: return "warn";
        }
    }

    void draw(PanelRect panel) {
        ui.box(panel, "panel", false);
        PanelRect inner = panel.pad(4);
        int toolbar = inner.h > 230 ? 24 : 18;
        PanelRect bar = inner.top(toolbar);
        int button = bar.w > 230 ? 36 : 21;
        ui.button(bar.right(button), "+Y", m.dy < R && m.player != null ? "above" : null);
        ui.button(bar.before(button + 2).right(button), "-Y", m.dy > -R && m.player != null ? "below" : null);
        ui.button(bar.before(2 * button + 4).right(38), "居中", m.player == null ? null : "center");
        PanelRect title = bar.before(2 * button + 46);
        ui.fill(title.left(2).pad(0, 4), "accent");
        ui.label(title.after(6), m.page == ConsoleModel.Page.OVERVIEW ? "现场总览" : "分层地图", "ink");

        int row = ui.line + (inner.h > 230 ? 7 : 4);
        PanelRect map = inner.below(toolbar + 3).above(2 * row + 2);
        ui.box(map, "well", true);
        PanelRect scope = map.pad(4);
        boolean wide = scope.w > scope.h + 92;
        PanelRect field = wide ? scope.before(74) : scope;
        int step = Math.min(field.w - 26, field.h) / SIDE;
        PanelRect grid = field.center(SIDE * step, SIDE * step);
        compass(field.left((field.w - grid.w) / 2).top(25));
        if (wide) legend(scope.right(70));
        else legend(inner.bottom(row));

        if (m.player != null) {
            cells(grid, step);
        } else {
            ui.center(grid, "等待玩家位置", "dim");
        }
        BlockPos3 pos = m.player == null ? null : m.player.offset(m.dx, m.dy, m.dz);
        PanelRect selected = inner.bottom(row * 2).top(row);
        ui.label(selected.before(35), position(pos), "accent");
        ui.right(selected.right(35), label(state(pos)), "ink");
        if (wide) ui.label(inner.bottom(row), m.page == ConsoleModel.Page.MAP ? evidence()
            : "点击格子查看现场  /  ±6 格", "dim");
    }

    String coverage() {
        if (snapshot == null || m.player == null) return "地图  未知";
        if (snapshot.degradedPartial()) return "地图  部分采样";
        int count = 0;
        for (int z = -R; z <= R; z++) {
            for (int x = -R; x <= R; x++) {
                BlockTopologyState cell = state(m.player.offset(x, m.dy, z));
                if (cell == null || cell == BlockTopologyState.UNLOADED) return "地图  部分未知";
                if (cell == BlockTopologyState.INTERACTABLE) count++;
            }
        }
        return "本层交互点  " + count;
    }

    String evidence() {
        if (snapshot == null) return "无现场快照";
        SnapshotStamp stamp = snapshot.stamp();
        String source = stamp.telemetrySource() == TelemetrySource.CLIENT_WORLD
            ? "客户端" : stamp.telemetrySource().name();
        return source + (snapshot.degradedPartial() ? " 部分快照" : " 快照")
            + "  T " + stamp.clientTick() + "  v" + stamp.version();
    }

    private void cells(PanelRect grid, int step) {
        ui.fill(grid, "grid");
        ui.fill(grid.row(R, SIDE, 0), "edge");
        ui.fill(grid.column(R, SIDE, 0), "edge");
        for (int z = -R; z <= R; z++) {
            for (int x = -R; x <= R; x++) {
                PanelRect tile = grid.row(z + R, SIDE, 0).column(x + R, SIDE, 0);
                BlockPos3 p = m.player.offset(x, m.dy, z);
                BlockTopologyState state = state(p);
                PanelRect square = tile.above(1).before(1);
                if (state == null || state == BlockTopologyState.UNLOADED) {
                    ui.fill(square, "canvas");
                    ui.fill(square.center(2, 2), color(state));
                } else {
                    ui.fill(square, color(state));
                    if (state == BlockTopologyState.SOLID) {
                        ui.fill(square.top(1), "dim");
                        ui.fill(square.bottom(1), "high");
                    } else if (state == BlockTopologyState.INTERACTABLE) {
                        ui.fill(square.center(step / 3, step / 3), "well");
                    }
                }
                if (x == 0 && z == 0) {
                    // The player marker is a projection, never a claim about occupancy at another Y.
                    ui.fill(square, "on");
                    ui.border(square.pad(1), "accent");
                    if (m.dy == 0) {
                        int cross = Math.max(3, (step / 4) * 2 - 1);
                        ui.fill(square.center(cross, 1), "accent");
                        ui.fill(square.center(1, cross), "accent");
                    }
                }
                if (x == m.dx && z == m.dz) {
                    ui.border(square, "accent");
                    ui.fill(grid.left(1).row(z + R, SIDE, 0), "accent");
                    ui.fill(grid.top(1).column(x + R, SIDE, 0), "accent");
                }
                if (ui.over(tile)) {
                    ui.border(tile, "ink");
                    ui.hint = position(p) + "  " + label(state);
                }
                ui.target(tile, "cell:" + x + ":" + z);
            }
        }
        for (int i = 0; i < SIDE; i++) {
            int length = i == R ? 4 : 2;
            PanelRect line = grid.row(i, SIDE, 0);
            ui.fill(new PanelRect(grid.right() + 2, line.y + step / 2, length, 1), i == R ? "accent" : "steel");
        }
    }

    private void compass(PanelRect area) {
        ui.center(area.top(ui.line), "N", "dim");
        PanelRect tip = area.below(ui.line + 1).top(9);
        ui.fill(tip.center(1, 9), "accent");
        ui.fill(tip.below(2).top(2).center(3, 2), "accent");
        ui.fill(tip.below(4).top(1).center(5, 1), "accent");
    }

    private void legend(PanelRect area) {
        boolean horizontal = area.h < 35;
        String[] labels = horizontal
            ? new String[] { "玩家", "实心", "交互", "未知" }
            : new String[] { "玩家", "实心", "可交互", "可穿过", "未加载", "未知" };
        String[] tones = { "accent", "steel", "info", "ok", "warn", "edge" };
        PanelRect list = area.top(21 * labels.length);
        for (int i = 0; i < labels.length; i++) {
            PanelRect r = horizontal ? area.column(i, labels.length, 0) : list.row(i, labels.length, 0);
            PanelRect swatch = r.left(10).center(7, 7);
            ui.fill(swatch, "rim");
            ui.fill(swatch.pad(1), horizontal && i == 3 ? "edge" : tones[i]);
            ui.label(r.after(11), labels[i], "mid");
        }
    }
}
