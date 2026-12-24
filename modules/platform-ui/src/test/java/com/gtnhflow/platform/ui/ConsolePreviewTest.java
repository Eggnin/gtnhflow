package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Rectangle;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.ui.ConsoleModel.Page;
import com.gtnhflow.platform.ui.ConsoleModel.State;

/** Run :platform-ui:test --tests '*ConsolePreviewTest' --rerun --info to regenerate PNGs. */
class ConsolePreviewTest {
    private final ConsoleRenderer renderer = new ConsoleRenderer();

    @Test
    void compact() throws IOException {
        gallery(320, 240);
    }

    @Test
    void standard() throws IOException {
        gallery(640, 360);
    }

    @Test
    void widescreen() throws IOException {
        gallery(854, 480);
    }

    private void gallery(int width, int height) throws IOException {
        State s = example();
        render(width, height, "overview", s, "pauseAll", "logs", "page:RESTRICTIONS", "task:0", "review:0");
        hud(width, height, s);
        s.page = Page.STORAGE;
        render(width, height, "storage", s, "page:OVERVIEW", "page:TASKS", "pauseAll");
        s.page = Page.OVERVIEW;
        s.layout = s.layout.toggleFill().resize("lower", 51).toggleLock();
        render(width, height, "locked", s, "pauseAll", "lock");
        s.layout = PanelPreferences.DEFAULT;
        s.page = Page.TASKS;
        s.index = 1; // Only the paused task can be explicitly discarded.
        render(width, height, "tasks", s, "next", "resume", "cancel");
        s.index = 0;
        s.page = Page.DIAGNOSTICS;
        render(width, height, "diagnostics", s, "logs", "pauseAll");
        DiagnosticsHealthSnapshot healthy = s.health;
        s.health = new DiagnosticsHealthSnapshot(DiagnosticsHealthState.WRITE_FAILED, 98, 100, 8, "无法写入本地目录");
        render(width, height, "fault", s, "logs", "pauseAll");
        s.health = healthy;
        s.page = Page.DEVICES;
        render(width, height, "devices", s, "next", "select:0", "select:1");
        s.page = Page.RESTRICTIONS;
        render(width, height, "restrictions", s, "clear");
        s.confirm = "clear";
        render(width, height, "confirm", s, "confirm", "back", "pauseAll");
        s.confirm = "";
        s.page = Page.SETTINGS;
        render(width, height, "settings", s, "theme", "hud");
        s.page = Page.OVERVIEW;
        s.theme = ConsoleThemes.byId("industrial");
        render(width, height, "industrial", s, "pauseAll", "page:SETTINGS");
        s.theme = ConsoleThemes.byId("alloy");
        render(width, height, "alloy", s, "pauseAll", "page:SETTINGS");
        s.theme = ConsoleThemes.next(s.theme.themeId());
        s.page = Page.DEVICES;
        render(width, height, "cryogenic", s, "prev", "next", "select:0");
        s.theme = ConsoleThemes.next(s.theme.themeId());
        s.page = Page.OVERVIEW;
        render(width, height, "quartz", s, "pauseAll", "logs");
        State empty = example();
        empty.tasks = Collections.emptyList();
        empty.restrictions = Collections.emptyList();
        empty.inventories = Collections.emptyList();
        render(width, height, "empty", empty, "pauseAll", "page:TASKS");
        empty.topology = null;
        empty.devices = Collections.emptyList();
        empty.page = Page.STORAGE;
        render(width, height, "empty-storage", empty, "pauseAll", "logs");
        empty.page = Page.DEVICES;
        render(width, height, "waiting", empty, "pauseAll", "logs");
        empty.page = Page.PLUGINS;
        render(width, height, "empty-plugins", empty, "pauseAll", "logs");
    }

    // ConsoleClient suppresses the HUD while a screen is open, so capture it separately.
    private void hud(int w, int h, State s) throws IOException {
        ConsoleModel model = new ConsoleModel(s);
        String label = ConsoleHud.label(model);
        assertNotNull(label);
        try (ConsolePreviewCanvas canvas = new ConsolePreviewCanvas(w, h)) {
            ConsoleHud.draw(canvas, model, w, h, label);
            assertTrue(canvas.labels.containsValue(label), "HUD text missing or clipped");
            canvas.save(w + "x" + h + "-hud");
        }
    }

    private void render(int w, int h, String scene, State s, String... required) throws IOException {
        String name = w + "x" + h + "-" + scene;
        Map<Rectangle, String> labels;
        try (ConsolePreviewCanvas canvas = new ConsolePreviewCanvas(w, h)) {
            renderer.draw(canvas, new ConsoleModel(s), w, h, -1, -1);
            canvas.save(name);
            labels = canvas.labels;
        }
        // Probe the actual pointer API including a one-pixel perimeter and stale targets from prior frames.
        Map<String, Rectangle> hits = new HashMap<>();
        for (int y = -1; y <= h; y++) {
            for (int x = -1; x <= w; x++) {
                String action = renderer.hit(x, y);
                if (action == null || action.isEmpty()) continue;
                Rectangle bounds = hits.get(action);
                if (bounds == null) hits.put(action, new Rectangle(x, y, 1, 1));
                else {
                    bounds.add(x, y);
                    bounds.add(x + 1, y + 1);
                }
            }
        }
        Rectangle screen = new Rectangle(0, 0, w, h);
        if (s.page == Page.OVERVIEW) {
            assertTrue(labels.containsValue("待核对 " + s.restrictions.size()), name + " missing restriction count");
            assertTrue(labels.containsValue("任务队列"), name + " missing task label");
        }
        if (s.confirm.isEmpty()) {
            for (Rectangle a : labels.keySet()) {
                for (Rectangle b : labels.keySet()) {
                    if (a != b && a.intersects(b)) {
                        throw new AssertionError(name + " overlapping labels: " + labels.get(a) + " / " + labels.get(b));
                    }
                }
            }
        }
        for (Map.Entry<String, Rectangle> hit : hits.entrySet()) {
            assertTrue(screen.contains(hit.getValue()), name + " outside viewport: " + hit);
        }
        for (String action : required) {
            Rectangle bounds = hits.get(action);
            assertNotNull(bounds, name + " missing " + action + " in " + hits.keySet());
            assertTrue(bounds.width >= 6 && bounds.height >= 6, name + " tiny " + action + " " + bounds);
            if (Arrays.asList("pauseAll", "logs", "confirm", "back", "clear", "theme", "hud", "resume", "cancel")
                .contains(action)) {
                assertTrue(hasLabel(labels, action, bounds),
                    name + " missing full label inside " + action + " " + bounds);
            }
        }
        if (!s.confirm.isEmpty()) {
            assertTrue(Arrays.asList("confirm", "back", "pauseAll").containsAll(hits.keySet()),
                name + " background controls still active: " + hits.keySet());
        }
    }

    private boolean hasLabel(Map<Rectangle, String> labels, String action, Rectangle bounds) {
        for (Map.Entry<Rectangle, String> label : labels.entrySet()) {
            Rectangle r = label.getKey();
            if (!bounds.contains(r) || label.getValue().endsWith("...") || label.getValue().trim().isEmpty()) continue;
            if (action.equals(renderer.hit(r.x, r.y))
                && action.equals(renderer.hit(r.x + r.width - 1, r.y + r.height - 1))) return true;
        }
        return false;
    }

    private static State example() {
        State s = new State();
        s.session = new SessionId("preview");
        s.dimension = new DimensionId(0);
        s.player = new BlockPos3(128, 64, -352);
        s.tick = 2400;
        s.hudEnabled = true;
        s.health = new DiagnosticsHealthSnapshot(DiagnosticsHealthState.HEALTHY, 32, 256, 0, "");
        TaskId id = new TaskId("T-021");
        s.tasks = Arrays.asList(
            new TaskSnapshot(id, TaskGeneration.INITIAL, "preview", TaskState.RECONCILING,
                "等待现场核对", null, null, 100),
            new TaskSnapshot(new TaskId("T-022"), TaskGeneration.INITIAL, "preview", TaskState.PAUSED,
                "区域检查", null, null, 120));
        BlockPos3 target = s.player.offset(3, 0, -2);
        s.restrictions = Collections.singletonList(new UnresolvedRestriction(
            new ResourceKey("preview", s.dimension, "131,64,-354"), id, new ActionId("A-004"),
            "SYNC_TIMEOUT", "状态已更新", "未收到同步回执", s.dimension, target, 100));
        Map<BlockPos3, BlockTopologyState> cells = new LinkedHashMap<>();
        int r = ConsoleModel.RADIUS;
        cells.put(s.player.offset(1, 1, -2), BlockTopologyState.INTERACTABLE);
        cells.put(target, BlockTopologyState.INTERACTABLE);
        cells.put(s.player.offset(-2, 0, 2), BlockTopologyState.INTERACTABLE);
        s.topology = new SparseTopologySnapshot(
            new SnapshotStamp(s.session, s.dimension, TelemetrySource.CLIENT_WORLD, 120, s.tick, 1),
            s.player.offset(-r, -r, -r), s.player.offset(r, r, r), cells,
            Collections.singleton(s.player.offset(r, 0, r)), false);
        s.devices = ConsoleSources.devices(s);
        TargetRef ref = new TargetRef(s.session, s.dimension, target, null, 1,
            new ResourceKey("preview", s.dimension, "A-01"));
        s.inventories = Collections.singletonList(new ContainerInventorySnapshot(ref,
            new SnapshotStamp(s.session, s.dimension, TelemetrySource.CONTAINER_SYNC, 120, s.tick - 3, 1), true,
            Arrays.asList(SlotSnapshot.occupied(0, new ItemKey("sample:alpha", 0), 32),
                SlotSnapshot.occupied(1, new ItemKey("sample:beta", 1), 48),
                SlotSnapshot.unknown(2), SlotSnapshot.empty(3),
                SlotSnapshot.zeroQuantity(4, new ItemKey("sample:gamma", 0)),
                SlotSnapshot.occupied(5, new ItemKey("sample:delta", 0), 64)),
            Collections.singletonList(FluidSlotSnapshot.occupied(0, new FluidKey("sample"), 750, 1000))));
        return s;
    }
}
