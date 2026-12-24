package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.ui.ConsoleModel.Page;
import com.gtnhflow.platform.ui.ConsoleModel.State;

final class ConsoleLayoutTest {
    private final ConsoleRenderer renderer = new ConsoleRenderer();

    @Test
    void mixedWidthTextFitsAcrossNavigationBreakpoints() {
        State state = example();
        for (int[] size : new int[][] {{320, 240}, {444, 240}, {480, 300}, {540, 240}, {940, 520}}) {
            for (Page page : Page.values()) {
                state.page = page;
                renderer.draw(new Bounds(size[0], size[1]), new ConsoleModel(state), size[0], size[1], -1, -1);
            }
        }
    }

    @Test
    void longEvidencePagesIndependentlyAndCannotClearAcrossDimensions() {
        State state = example();
        state.page = Page.RESTRICTIONS;
        Bounds first = draw(state);
        assertTrue(first.text.contains("下一页"));
        assertTrue(hasAction("detail:1"));
        assertTrue(hasAction("clear"));
        state.detailPage = 1;
        assertTrue(draw(state).text.contains("上一页"));
        assertTrue(hasAction("detail:0"));
        state.dimension = new DimensionId(1);
        draw(state);
        assertFalse(hasAction("clear"));
    }

    @Test
    void mapDistinguishesAirUnknownAndIncompleteCoverage() {
        State state = example();
        SnapshotStamp stamp = new SnapshotStamp(state.session, state.dimension, TelemetrySource.CLIENT_WORLD, 1, 2, 3);
        BlockPos3 p = state.player;
        state.topology = new SparseTopologySnapshot(stamp, p.offset(-6, 0, -6), p.offset(6, 0, 6),
            Collections.singletonMap(p, BlockTopologyState.INTERACTABLE), Collections.emptySet(), false);
        TopologyPanel map = new TopologyPanel(null, new ConsoleModel(state));
        assertEquals("本层交互点  1", map.coverage());
        assertEquals(BlockTopologyState.AIR, map.state(p.offset(1, 0, 0)));
        assertNull(map.state(p.offset(0, 1, 0)));
        state.topology = new SparseTopologySnapshot(stamp, p, p, Collections.emptyMap(), Collections.emptySet(), true);
        map = new TopologyPanel(null, new ConsoleModel(state));
        assertNull(map.state(p));
        assertEquals("地图  部分采样", map.coverage());
        state.session = new SessionId("changed");
        assertEquals("地图  未知", new TopologyPanel(null, new ConsoleModel(state)).coverage());
    }

    private Bounds draw(State state) {
        Bounds canvas = new Bounds(320, 240);
        renderer.draw(canvas, new ConsoleModel(state), 320, 240, -1, -1);
        return canvas;
    }

    private boolean hasAction(String id) {
        for (int y = 0; y < 240; y++) {
            for (int x = 0; x < 320; x++) if (id.equals(renderer.hit(x, y))) return true;
        }
        return false;
    }

    private static State example() {
        State s = new State();
        s.health = new DiagnosticsHealthSnapshot(DiagnosticsHealthState.WRITE_FAILED, 99, 100, 88, "记录失败");
        s.session = new SessionId("session");
        s.dimension = new DimensionId(0);
        s.player = new BlockPos3(-12345678, 64, 12345678);
        s.stopped = true;
        TaskId task = new TaskId("task");
        String value = String.join("", Collections.nCopies(28, "中英混排 ABC §a"));
        s.tasks = Arrays.asList(
            new TaskSnapshot(task, TaskGeneration.INITIAL, "sample", TaskState.PAUSED, value, null, null, 1),
            new TaskSnapshot(new TaskId("other"), TaskGeneration.INITIAL, "sample", TaskState.RUNNING, "", null, null, 2));
        s.restrictions = Collections.singletonList(new UnresolvedRestriction(new ResourceKey("test", s.dimension, "key"),
            task, new ActionId("action"), "UNKNOWN", value, value, s.dimension, s.player, 3));
        return s;
    }

    private static final class Bounds implements PanelCanvas {
        final int width, height;
        final List<PanelRect> labels = new ArrayList<>();
        final List<String> text = new ArrayList<>();

        Bounds(int width, int height) {
            this.width = width;
            this.height = height;
        }

        public void fill(int x, int y, int w, int h, int argb) {
            assertTrue(x >= 0 && y >= 0 && w > 0 && h > 0 && x + w <= width && y + h <= height);
        }

        public void text(String value, int x, int y, int argb) {
            assertFalse(value.contains("§"));
            PanelRect next = new PanelRect(x, y, width(value), lineHeight());
            fill(x, y, next.w, next.h, argb);
            for (int i = 0; i < labels.size(); i++) {
                PanelRect old = labels.get(i);
                if (next.x < old.right() && next.right() > old.x && next.y < old.end() && next.end() > old.y) {
                    throw new AssertionError(value + " overlaps " + text.get(i));
                }
            }
            labels.add(next);
            text.add(value);
        }

        public int width(String value) {
            return value.codePoints().map(c -> c > 127 ? 10 : 6).sum();
        }

        public int lineHeight() { return 10; }
    }
}
