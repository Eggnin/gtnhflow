package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.ui.*;
import com.gtnhflow.api.publicapi.ui.UiItemDrop.Source;
import com.gtnhflow.platform.ui.adapter.ViewerSource;

/** From visible source pixels through a real mounted panel and the host command dispatcher. */
class ViewerRailsTest implements PanelCanvas, ViewerSource {
    private final List<DiagnosticsEvent> events = new ArrayList<>();
    private final FlowConsoleTest host = new FlowConsoleTest() {
        @Override public void record(DiagnosticsEvent event) { events.add(event); }
    };
    private final FlowConsole console = new FlowConsole(host, () -> fail("Unexpected pause"));
    private final ConsoleRenderer renderer = new ConsoleRenderer();
    private final ViewerRails rails = new ViewerRails(this, renderer, console);
    private final UiEntryKey key = new UiEntryKey("sample", "one");
    private final List<UiCommand> received = new ArrayList<>();
    private final Map<Source, int[]> first = new EnumMap<>(Source.class);
    private final UiCell target = UiCell.target("target", SlotSnapshot.empty(0), "reset");
    private UiPanelModel panel = panel(1, target);
    private int width = 640, height = 360, x, y, shift, paints;
    private UiCommandDispatcher channel;
    private boolean bookmarksHidden;
    private boolean stopWhileRefreshing;
    private int closedFrames;
    private String payload = "private-tag";

    @BeforeEach
    void setup() {
        console.bind(host, host, host, () -> 1, () -> 10, () -> fail("Unexpected log request"));
        register();
        console.open(false);
        console.dispatch("entry:0");
    }

    private void register() {
        console.register(new UiSlotRegistration(key, UiSlotKind.NAVIGATION, "sample", 0, (kit, dispatcher) -> {
            channel = dispatcher;
            return new UiViewHandle() {
                public UiEntryKey entryKey() { return key; }
                public UiPanelModel panel() {
                    if (stopWhileRefreshing) host.triggerEmergencyStop("during callback");
                    return panel;
                }
                public void onCommand(UiCommand command) { received.add(command); }
                public void onDispose() {}
            };
        }));
    }

    private UiPanelModel panel(int version, UiCell cell) {
        return new UiPanelModel(new AsyncRequestVersion(version), Collections.singletonList("text"),
            Collections.singletonMap("regular", "button"), UiLayout.grid(2, Collections.singletonList(cell)));
    }

    private void render() {
        console.tick();
        first.clear();
        x = y = -1;
        paints = 0;
        ConsoleModel frame = console.model();
        renderer.draw(this, frame, width, height, -1, -1);
        rails.draw(frame, width, height, 0, 0);
    }

    private void press(Source side) {
        assertTrue(x > 0 && y > 0);
        int[] cell = first.get(side);
        assertNotNull(cell);
        assertTrue(rails.press(cell[0], cell[1]));
        assertTrue(rails.dragging());
    }

    @Test
    void bothSidesDeliverOnceAcrossEquivalentTicksAndNeverInvokeShellCommands() {
        for (int[] size : new int[][] {{320, 240}, {640, 360}, {854, 480}}) {
            width = size[0];
            height = size[1];
            for (Source side : Source.values()) {
                render();
                press(side);
                render();
                console.tick();
                assertTrue(rails.release(x, y));
                assertFalse(rails.release(x, y));
                UiCommand command = received.get(received.size() - 1);
                assertEquals(key, command.sourceEntry());
                assertEquals("reset", command.commandId());
                UiItemDrop payload = command.itemDrop().get();
                assertEquals(side, payload.source());
                assertEquals(read(side, 0).get(), payload.item());
                assertEquals(panel.version(), payload.version());
                assertFalse(host.isEmergencyStopped());
            }
        }
        assertEquals(6, received.size());
        assertEquals(6, events.stream().filter(e -> e.reasonCode().equals("item_drop")).count());
        assertFalse(events.stream().anyMatch(e -> e.details().toString().contains("private-tag")));
    }

    @Test
    void changingDataEvenWithoutBumpingTheVersionInvalidatesTheDrag() {
        render();
        press(Source.BOOKMARKS);
        panel = panel(1, UiCell.target("changed", SlotSnapshot.empty(0), "reset"));
        assertFalse(rails.release(x, y));
        render();
        panel = panel(1, target);
        render();
        press(Source.CATALOG);
        panel = panel(2, target);
        console.tick();
        assertFalse(rails.release(x, y));
        render();
        press(Source.CATALOG);
        console.unregister(key);
        register();
        console.tick();
        assertFalse(rails.release(x, y));
        assertTrue(received.isEmpty());
    }

    @Test
    void hidingOneSideDuringDragCancelsItAndLeavesTheOtherSideAvailable() {
        render();
        press(Source.BOOKMARKS);
        bookmarksHidden = true;
        render();
        assertFalse(rails.dragging());
        assertFalse(first.containsKey(Source.BOOKMARKS));
        assertFalse(rails.release(x, y));
        press(Source.CATALOG);
        assertTrue(rails.release(x, y));
        assertEquals(1, received.size());
    }

    @Test
    void blockedOrReplacedSourcesCannotFallThroughToButtons() {
        render();
        press(Source.BOOKMARKS);
        shift++;
        assertFalse(rails.release(x, y));
        render();
        press(Source.CATALOG);
        assertFalse(rails.release(0, 0));
        render();
        press(Source.CATALOG);
        host.triggerEmergencyStop("test");
        assertFalse(rails.release(x, y));
        console.tick();
        console.dispatch("reset");
        render();
        assertEquals(0, paints);
        assertFalse(renderer.acceptsDrops());
        assertTrue(received.isEmpty());
    }

    @Test
    void resizingSwitchingClosingAndUnloadingCancelPendingSelection() {
        render();
        press(Source.BOOKMARKS);
        rails.reset();
        assertFalse(rails.release(x, y));
        render();
        press(Source.CATALOG);
        console.dispatch("page:TASKS");
        assertFalse(rails.release(x, y));
        console.dispatch("entry:0");
        render();
        press(Source.CATALOG);
        console.close();
        console.open(false);
        console.dispatch("entry:0");
        assertFalse(rails.release(x, y));
        render();
        press(Source.BOOKMARKS);
        console.sessionChanged();
        assertFalse(rails.release(x, y));
        assertTrue(received.isEmpty());
    }

    @Test
    void finalRefreshRechecksStopAndCanonicalTagChangesBlockDelivery() {
        render();
        assertEquals(1, closedFrames);
        press(Source.BOOKMARKS);
        payload = "different";
        assertFalse(rails.release(x, y));
        render();
        press(Source.CATALOG);
        stopWhileRefreshing = true;
        assertFalse(rails.release(x, y));
        assertTrue(host.isEmergencyStopped());
        assertTrue(received.isEmpty());
        assertEquals(2, closedFrames);
    }

    @Test
    void viewerPageIsLocalAndOnlyVisibleDeclaredTargetsEnableTheSources() {
        render();
        int[] right = first.get(Source.CATALOG);
        assertTrue(rails.scroll(right[0], right[1], false));
        render();
        assertTrue(first.get(Source.CATALOG)[2] > 0);
        assertEquals(0, first.get(Source.BOOKMARKS)[2]);
        press(Source.CATALOG);
        assertTrue(rails.release(x, y));
        assertTrue(received.get(0).itemDrop().get().item().meta() > 0);
        console.dispatch("detail:1");
        render();
        assertEquals(0, paints);
        assertFalse(renderer.acceptsDrops());
        console.dispatch("activate:0");
        assertEquals("regular", received.get(1).commandId());
        console.dispatch("detail:0");
        console.dispatch("fill");
        render();
        assertEquals(0, paints);
    }

    @Test
    void paddingAndEmptyViewerWheelEventsNeverSelectAnotherPlugin() {
        render();
        assertTrue(rails.scroll(0, 1, false), "bookmarks padding");
        assertTrue(rails.scroll(width - 1, 1, false), "catalog padding");
        render();
        assertTrue(first.get(Source.CATALOG)[2] > 0);
        assertTrue(first.get(Source.BOOKMARKS)[2] > 0);
        bookmarksHidden = true;
        render();
        assertTrue(rails.scroll(10, 10, true));
        assertFalse(rails.scroll(width / 2, height / 2, true));
    }

    @Test
    void aChangedThenRestoredViewCannotReviveAnOldGesture() {
        render();
        press(Source.BOOKMARKS);
        console.dispatch("page:TASKS");
        console.dispatch("entry:0");
        render();
        assertFalse(rails.release(x, y));
        assertTrue(received.isEmpty());
        render();
        press(Source.CATALOG);
        panel = panel(1, UiCell.target("other", SlotSnapshot.empty(0), "reset"));
        console.tick();
        panel = panel(1, target);
        render();
        assertFalse(rails.release(x, y));
        assertTrue(received.isEmpty());
    }

    @Test
    void resizeWithoutASeparateInitCallbackInvalidatesBothSourceAndOldHit() {
        render();
        press(Source.CATALOG);
        width += 120;
        render();
        assertFalse(rails.dragging());
        assertFalse(rails.release(x, y));
        assertTrue(received.isEmpty());
    }

    @Test
    void sourceWindowStaysOnTheSameItemWhenTheNumberOfColumnsChanges() {
        render();
        int[] p = first.get(Source.CATALOG);
        for (int i = 0; i < 3; i++) assertTrue(rails.scroll(p[0], p[1], false));
        render();
        int anchor = first.get(Source.CATALOG)[2];
        assertTrue(anchor > 0);
        width = 854;
        render();
        int start = first.get(Source.CATALOG)[2];
        assertTrue(start <= anchor && start + paints / 2 > anchor, "lost cursor after reflow " + start);
    }

    @Test
    void neitherTextCommandsNorPluginDispatchCanForgeDrops() {
        render();
        UiItemDrop fake = new UiItemDrop(Source.CATALOG, read(Source.CATALOG, 0).get(), panel.version());
        channel.dispatch(UiCommand.itemDrop(key, "reset", fake, 0));
        channel.dispatch(UiCommand.itemDrop(key, "regular", fake, 0));
        channel.dispatch(new UiCommand(key, "reset", Collections.emptyMap(), 0));
        console.dispatch("item_drop:reset");
        assertTrue(received.isEmpty());
    }

    @Test
    void projectedDropRegionsFollowZoomPanAndReflowButNeverSurviveReplacement() {
        UiLayout layout = UiLayout.tree(UiLayout.Direction.DOWN, Arrays.asList(UiCell.label("root"), target), -1, 0);
        panel = new UiPanelModel(new AsyncRequestVersion(2), Collections.emptyList(), Collections.emptyMap(), layout);
        render();
        int startX = x, startY = y;
        TreeViewport tree = renderer.tree();
        assertEquals(1, tree.hit(x, y));
        tree.pan(56, 10);
        render();
        assertEquals(startX + 56, x);
        assertEquals(startY + 10, y);
        press(Source.BOOKMARKS);
        assertFalse(rails.release(startX - 16, startY));
        panel = new UiPanelModel(new AsyncRequestVersion(3), Collections.emptyList(), Collections.emptyMap(), layout);
        render();
        assertSame(tree, renderer.tree(), "a new version with unchanged geometry should keep the camera");
        assertEquals(startX + 56, x);
        width += 140;
        render();
        assertSame(tree, renderer.tree());
        assertEquals(1, tree.hit(x, y));
        press(Source.CATALOG);
        assertTrue(rails.release(x, y));
        tree.zoom(x, y, false);
        render();
        assertFalse(renderer.acceptsDrops(), "unreadable nodes must not accept a drop");
        assertEquals(0, paints);
        tree.reset();
        render();
        assertTrue(renderer.acceptsDrops());
        assertTrue(tree.branch(x, y - 32, false));
        render();
        assertFalse(renderer.acceptsDrops());
        console.unregister(key);
        register();
        render();
        assertNotSame(tree, renderer.tree());
        assertTrue(renderer.acceptsDrops());
        assertEquals(1, received.size());
    }

    @Test
    void focusAndFoldOnlyChangeTheMountedSubtree() {
        UiLayout layout = UiLayout.tree(UiLayout.Direction.DOWN, Arrays.asList(
            UiCell.label("root"), UiCell.label("group"), target, UiCell.label("peer")), -1, 0, 1, 0);
        panel = new UiPanelModel(new AsyncRequestVersion(2), Collections.emptyList(), Collections.emptyMap(), layout);
        render();
        TreeViewport tree = renderer.tree();
        int atX = x, atY = y - 32;
        assertEquals(1, tree.hit(atX, atY));
        assertTrue(tree.branch(atX, atY, true));
        render();
        assertEquals(1, tree.hit(atX, atY));
        assertEquals(-1, tree.hit(atX + 92, atY));
        assertTrue(tree.branch(atX, atY, false));
        render();
        assertFalse(renderer.acceptsDrops());
        assertTrue(tree.branch(atX, atY, false));
        render();
        assertTrue(renderer.acceptsDrops());
        tree.reset();
        render();
        assertEquals(3, tree.hit(atX + 92, atY));
        assertTrue(received.isEmpty());
    }

    @Test
    void deepTreeTargetsRemainReachableInEitherDirection() {
        List<UiCell> cells = new ArrayList<>();
        for (int i = 0; i < 253; i++) cells.add(UiCell.label("node"));
        cells.add(target);
        int[] parents = new int[254];
        for (int i = 0; i < 36; i++) parents[i] = i - 1;
        Arrays.fill(parents, 36, parents.length, 34);
        for (UiLayout.Direction direction : UiLayout.Direction.values()) {
            panel = new UiPanelModel(new AsyncRequestVersion(direction.ordinal() + 2), Collections.emptyList(),
                Collections.emptyMap(), UiLayout.tree(direction, cells, parents));
            console.tick();
            for (int page = 0; page < 254; page++) {
                console.dispatch("detail:" + page);
                render();
                if (renderer.acceptsDrops()) break;
            }
            press(Source.BOOKMARKS);
            assertTrue(rails.release(x, y));
        }
        assertEquals(2, received.size());
    }

    public void endFrame() { closedFrames++; }

    public int size(Source side) { return bookmarksHidden && side == Source.BOOKMARKS ? 0 : 500; }

    public Optional<ItemKey> read(Source side, int index) {
        return Optional.of(new ItemKey("sample:" + side, index + shift, new NbtDigest("k", payload)));
    }

    public Optional<ItemKey> draw(Source side, int index, int px, int py, ItemKey previous) {
        paints++;
        assertTrue(px >= 0 && py >= 0 && px + 16 <= width && py + 16 <= height);
        first.putIfAbsent(side, new int[] {px + 8, py + 8, index});
        return read(side, index);
    }

    public void fill(int x, int y, int w, int h, int color) {
        assertTrue(x >= 0 && y >= 0 && x + w <= width && y + h <= height);
    }

    public void text(String value, int x, int y, int color) {
        if (value.equals("target")) {
            this.x = x + 1;
            this.y = y + 1;
        }
    }
    public int width(String text) { return text.length() * 6; }
    public int lineHeight() { return 9; }
}
