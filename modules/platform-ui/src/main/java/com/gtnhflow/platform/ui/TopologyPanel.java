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
    private int highlightX = Integer.MIN_VALUE, highlightZ;

    void highlight(int dx, int dz) {
        highlightX = dx;
        highlightZ = dz;
    }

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

    static String label(BlockTopologyState state) {
        if (state == null) return "未知";
        switch (state) {
            case SOLID: return "实心";
            case INTERACTABLE: return "交互点";
            case AIR: return "空气";
            case PASSABLE_NON_AIR: return "可穿过";
            default: return "未加载";
        }
    }

    BlockPos3 pos(int dx, int dz) {
        return m.player == null ? null : m.player.offset(dx, m.dy, dz);
    }

    void draw(PanelRect panel) {
        ui.box(panel, "screen", true);
        PanelRect inner = panel.pad(4);
        boolean overview = m.page == ConsoleModel.Page.OVERVIEW;
        boolean wide = inner.w >= 212;
        int height = inner.h >= 230 ? 21 : 17;
        PanelRect head = inner.top(height);
        if (overview) {
            ui.button(head.left(46), "现场地图", "page:MAP");
            ui.button(head.after(48).left(46), "任务关系", "links");
        } else {
            ui.label(head.after(4).left(68), "分层地图", "white");
            ui.button(head.right(49), "回总览", "page:OVERVIEW");
        }
        boolean inline = overview && wide;
        PanelRect controls = inline ? head.after(97) : inner.below(height + 2).top(height);
        layerControls(controls);
        int foot = inner.h >= 225 ? 40 : 33;
        PanelRect field = inner.below((height + 2) * (inline ? 1 : 2)).above(foot);
        ui.fill(field, "screen");
        int step = Math.min((field.w - 13) / SIDE, (field.h - 2) / SIDE);
        PanelRect grid = field.center(SIDE * step, SIDE * step);
        if (m.player == null || step < 4) {
            ui.center(field, m.player == null ? "等待玩家位置" : "请调小界面缩放", "pale");
        } else {
            compass(field.left((field.w - grid.w) / 2).top(25));
            cells(grid, step);
        }

        PanelRect status = inner.bottom(foot).pad(2, 1);
        PanelRect selected = status.top(status.h / 2);
        ui.label(selected.before(34), position(pos(m.dx, m.dz)), "gold");
        ui.right(selected.right(34), label(state(pos(m.dx, m.dz))), "white");
        legend(status.below(selected.h));
    }

    private void layerControls(PanelRect area) {
        int side = area.w > 142 ? 28 : 20;
        ui.button(area.left(side), "-Y", m.dy > -R && m.player != null ? "below" : null);
        ui.button(area.right(side), "+Y", m.dy < R && m.player != null ? "above" : null);
        String y = m.player == null ? "?" : String.valueOf(m.player.y() + m.dy);
        ui.button(area.pad(side + 2, 0), area.w < 127 ? "Y " + y : "居中  Y " + y, m.player == null ? null : "center");
        if (ui.over(area)) ui.hint = "上下切层 · 点击高度回到玩家";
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

    void thumbnail(PanelRect bounds) {
        ui.box(bounds, "screen", true);
        PanelRect area = bounds.pad(3);
        int step = Math.min(area.w, area.h) / SIDE;
        if (snapshot == null || m.player == null || step < 3) {
            ui.center(area, "无现场快照", "pale");
        } else {
            PanelRect grid = area.center(SIDE * step, SIDE * step);
            for (int z = -R; z <= R; z++) {
                for (int x = -R; x <= R; x++) {
                    BlockTopologyState cell = state(pos(x, z));
                    String tone = cell == null ? "mesh" : cell == BlockTopologyState.UNLOADED ? "gold"
                        : cell == BlockTopologyState.INTERACTABLE ? "cyan"
                        : cell == BlockTopologyState.SOLID ? "muted"
                        : cell == BlockTopologyState.PASSABLE_NON_AIR ? "mint" : "plate";
                    PanelRect tile = grid.row(z + R, SIDE, 0).column(x + R, SIDE, 0);
                    ui.fill(tile.above(1).before(1), tone);
                    if (m.dx == x && m.dz == z) ui.border(tile, "gold");
                    if (x == highlightX && z == highlightZ) ui.border(tile, "white");
                }
            }
        }
        if (ui.over(bounds)) ui.hint = "打开分层地图";
        ui.target(bounds, "page:MAP");
    }

    private void cells(PanelRect grid, int step) {
        ui.fill(grid, "mesh");
        for (int z = -R; z <= R; z++) {
            for (int x = -R; x <= R; x++) {
                PanelRect tile = grid.row(z + R, SIDE, 0).column(x + R, SIDE, 0);
                BlockPos3 p = pos(x, z);
                BlockTopologyState state = state(p);
                PanelRect square = tile.above(1).before(1);
                if (state == null || state == BlockTopologyState.UNLOADED) {
                    ui.fill(square, "screen");
                    int size = Math.max(1, step / 6);
                    ui.fill(square.center(size, size), state == null ? "muted" : "gold");
                } else if (state == BlockTopologyState.SOLID) {
                    ui.fill(square, "plate");
                    ui.fill(square.top(1), "muted");
                    ui.fill(square.left(1), "muted");
                    ui.fill(square.bottom(1), "screen");
                } else if (state == BlockTopologyState.INTERACTABLE) {
                    ui.fill(square, "cyan");
                    ui.fill(square.pad(2), "screen");
                    ui.fill(square.center(Math.max(1, step / 4), Math.max(1, step / 4)), "cyan");
                } else if (state == BlockTopologyState.PASSABLE_NON_AIR) {
                    ui.fill(square, "plate");
                    ui.fill(square.pad(1), "mint");
                } else ui.fill(square, x == 0 || z == 0 ? "plate" : "screen");
                if (x == 0 && z == 0) {
                    ui.border(square, "gold");
                    if (m.dy == 0) {
                        int cross = Math.max(3, (step / 4) * 2 - 1);
                        ui.fill(square.center(cross, 1), "gold");
                        ui.fill(square.center(1, cross), "gold");
                    }
                }
                if (x == m.dx && z == m.dz) {
                    ui.border(square, "gold");
                    ui.fill(grid.left(1).row(z + R, SIDE, 0), "gold");
                    ui.fill(grid.top(1).column(x + R, SIDE, 0), "gold");
                }
                if (x == highlightX && z == highlightZ) ui.border(square, "white");
                if (ui.over(tile)) {
                    ui.border(tile, "white");
                    ui.hint = position(p) + "  " + label(state);
                }
                ui.target(tile, "cell:" + x + ":" + z);
            }
        }
        for (int i = 0; i < SIDE; i++) {
            PanelRect line = grid.row(i, SIDE, 0);
            ui.fill(new PanelRect(grid.right() + 1, line.y + step / 2, i == R ? 4 : 2, 1),
                i == R ? "gold" : "muted");
        }
    }

    private void compass(PanelRect area) {
        ui.center(area.top(ui.line), "N", "muted");
        PanelRect tip = area.below(ui.line + 1).top(9);
        ui.fill(tip.center(1, 9), "gold");
        ui.fill(tip.below(2).top(2).center(3, 2), "gold");
        ui.fill(tip.below(4).top(1).center(5, 1), "gold");
    }

    private void legend(PanelRect area) {
        String[] labels = { "玩家", "实心", "交互", "未知", "穿过", "未载" };
        String[] tones = { "gold", "muted", "cyan", "mesh", "mint", "gold" };
        int count = area.w < 184 ? 4 : 6;
        for (int i = 0; i < count; i++) {
            PanelRect r = area.column(i, count, 0);
            PanelRect key = r.left(8).center(6, 6);
            ui.fill(key, tones[i]);
            if (i == 3 || i == 5) ui.fill(key.pad(1), "screen");
            ui.label(r.after(9), labels[i], "pale");
        }
    }
}
