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
    void splitLimitsAndModalControlsStayInsideTheScaledWindow() {
        State s = example();
        for (int[] size : new int[][] {{320, 240}, {340, 260}, {426, 240}, {476, 254}, {512, 288},
            {640, 360}, {800, 480}, {1280, 720}}) {
            for (int ratio : new int[] {1, 20, 40, 60, 85}) {
                s.layout = PanelPreferences.DEFAULT.resize("left", ratio).resize("lower", ratio)
                    .resize("right", 86 - ratio).resize("east", ratio).resize("west", ratio);
                for (Page page : new Page[] {Page.OVERVIEW, Page.STORAGE, Page.DEVICES}) {
                    s.page = page;
                    renderer.draw(new Bounds(size[0], size[1]), new ConsoleModel(s), size[0], size[1], -1, -1);
                }
            }
        }
    }

    @Test
    void dragPreviewIsIndependentUntilOneReleaseAndCannotSurviveLockOrPageChange() {
        State s = example();
        ConsoleModel frame = new ConsoleModel(s);
        PanelDrag drag = renderer.drag();
        ConsoleLayout base = drag.layout(frame, 640, 360);
        for (String side : Arrays.asList("left", "right", "lower", "east", "west")) {
            renderer.draw(new Bounds(640, 360), frame, 640, 360, -1, -1);
            PanelRect r = base.edge(side);
            String command = renderer.hit(r.x + 1, r.y + 1);
            assertEquals("drag:" + side, command);
            drag.start(command, frame, r.x, r.y, 640, 360);
            drag.move(r.x + 21, r.y + 24, 640);
            assertTrue(drag.active(side));
            ConsoleLayout moved = drag.layout(frame, 640, 360);
            assertTrue(r.x != moved.edge(side).x || r.y != moved.edge(side).y);
            assertTrue(drag.finish().startsWith("split:" + side + ":"));
            assertNull(drag.finish());
        }
        drag.start("drag:left", frame, 30, 10, 640, 360);
        s.page = Page.TASKS;
        drag.layout(new ConsoleModel(s), 640, 360);
        assertFalse(drag.active());
        s.page = Page.OVERVIEW;
        s.layout = s.layout.toggleLock();
        renderer.draw(new Bounds(640, 360), new ConsoleModel(s), 640, 360, -1, -1);
        assertNull(renderer.hit(base.leftEdge.x, base.leftEdge.y));
    }

    @Test
    void changesInViewportAndMinimumBoundsDoNotCommitPhantomMovement() {
        ConsoleModel frame = new ConsoleModel(example());
        PanelDrag drag = renderer.drag();
        ConsoleLayout layout = drag.layout(frame, 640, 360);
        PanelRect edge = layout.leftEdge;
        drag.start("drag:left", frame, edge.x, edge.y, 640, 360);
        drag.move(edge.x + 18, edge.y, 640);
        drag.layout(frame, 800, 450);
        assertNull(drag.finish(), "resizing while captured");
        PanelRect outside = layout.westEdge;
        drag.start("drag:west", frame, outside.x, outside.y, 640, 360);
        drag.move(outside.x + 1, outside.y, 640);
        ConsoleLayout preview = drag.layout(frame, 640, 360);
        assertTrue(preview.frame.x >= layout.frame.x, "rightward movement moved the panel left");
    }

    @Test
    void reservedMarginsEitherCloseOrFitAnEntireSourceCell() {
        for (int width : new int[] {320, 340, 420, 800, 1800}) {
            for (int percent = 1; percent <= 35; percent++) {
                PanelPreferences p = PanelPreferences.DEFAULT.resize("west", percent).resize("east", percent);
                ConsoleLayout layout = new ConsoleLayout(width, 240, p, true);
                assertTrue(layout.frame.x == 0 || layout.frame.x >= 18);
                assertTrue(width - layout.frame.right() == 0 || width - layout.frame.right() >= 18);
                assertTrue(layout.frame.w >= 280);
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
    void everySizeUsesTheSameFourIconOnlyTargetsAndNoSpatialControls() {
        State s = example();
        String[] routes = {"page:OVERVIEW", "page:STORAGE", "page:TASKS", "page:DEVICES"};
        assertEquals(4, ConsoleTab.values().length);
        for (int[] size : new int[][] {{320, 240}, {640, 360}, {854, 480}}) {
            ConsoleLayout layout = new ConsoleLayout(size[0], size[1], s.layout);
            for (Page page : Page.values()) {
                s.page = page;
                Bounds canvas = new Bounds(size[0], size[1]);
                renderer.draw(canvas, new ConsoleModel(s), size[0], size[1], -1, -1);
                PanelRect rail = layout.navigation;
                for (int i = 0; i < routes.length; i++) {
                    int y = rail.y + 3 + i * (layout.key + 3);
                    assertEquals(routes[i], renderer.hit(rail.x + rail.w / 2, y + layout.key / 2));
                    assertNull(renderer.hit(rail.x + rail.w / 2, y + layout.key + 1));
                }
                for (int i = 0; i < canvas.labels.size(); i++) {
                    PanelRect label = canvas.labels.get(i);
                    if (rail.contains(label.x, label.y)) assertEquals("2", canvas.text.get(i));
                    assertFalse(canvas.text.get(i).contains("地图"));
                }
                for (int y = 0; y < size[1]; y += 3) for (int x = 0; x < size[0]; x += 3) {
                    String action = renderer.hit(x, y);
                    if (action != null) assertFalse(action.startsWith("cell:") || action.equals("links")
                        || action.equals("above") || action.equals("below"));
                }
            }
        }
    }

    @Test
    void nearbyPointsExcludeUnknownUnloadedAndForeignCellsAndSortByDistance() {
        State s = example();
        BlockPos3 p = s.player;
        java.util.Map<BlockPos3, BlockTopologyState> cells = new java.util.LinkedHashMap<>();
        cells.put(p.offset(4, 0, 0), BlockTopologyState.INTERACTABLE);
        cells.put(p.offset(1, 0, 0), BlockTopologyState.SOLID);
        cells.put(p.offset(0, 1, 0), BlockTopologyState.INTERACTABLE);
        cells.put(p.offset(3, 0, 0), BlockTopologyState.INTERACTABLE);
        cells.put(p.offset(10, 0, 0), BlockTopologyState.INTERACTABLE);
        s.topology = new SparseTopologySnapshot(
            new SnapshotStamp(s.session, s.dimension, TelemetrySource.CLIENT_WORLD, 1, 2, 3),
            p.offset(-6, -6, -6), p.offset(6, 6, 6), cells, Collections.singleton(p.offset(3, 0, 0)), true);
        s.devices = ConsoleSources.devices(s);
        assertEquals(Arrays.asList(p.offset(0, 1, 0), p.offset(4, 0, 0)), s.devices);
        s.page = Page.DEVICES;
        draw(s);
        assertTrue(hasAction("select:0"));
        assertTrue(hasAction("select:1"));
        s.session = new SessionId("changed");
        assertTrue(ConsoleSources.devices(s).isEmpty());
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
