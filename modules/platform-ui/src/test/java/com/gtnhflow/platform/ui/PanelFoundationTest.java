package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;
import com.gtnhflow.api.publicapi.ui.UiCell;
import com.gtnhflow.api.publicapi.ui.UiLayout;
import com.gtnhflow.platform.ui.PanelFlex.Track;
import com.gtnhflow.platform.ui.adapter.layout.VirtualHeightIndex;

class PanelFoundationTest {
    private final Canvas canvas = new Canvas();
    private final PanelInput input = new PanelInput();
    private final PanelWidgets widgets = new PanelWidgets(canvas, ConsoleThemes.byId("alloy"), input.begin(), 12, 8);

    @Test
    void flexRedistributesAfterSaturationAndRoundsSharedEdges() {
        PanelRect area = new PanelRect(11, 15, 101, 104);
        PanelRect[] columns = PanelFlex.columns(area, 2, Track.fixed(10),
            new Track(20, 15, 26, 1, 1), new Track(20, 10, 80, 2, 1));
        assertEquals(10, columns[0].w);
        assertEquals(26, columns[1].w);
        assertEquals(61, columns[2].w);
        assertEquals(area.right(), columns[2].right());
        PanelRect[] rows = PanelFlex.rows(area, 4, new Track(90, 80, 100, 0, 1),
            new Track(50, 1, 60, 0, 1));
        assertEquals(80, rows[0].h);
        assertEquals(20, rows[1].h);
        assertEquals(area.end(), rows[1].end());
        assertThrows(IllegalArgumentException.class, () -> PanelFlex.rows(area, 5, Track.fixed(100), Track.fill(2)));
        for (int width = 1; width < 1500; width++) {
            PanelRect[] cells = PanelFlex.columns(new PanelRect(0, 0, width, 8), 0,
                Track.fill(0), Track.fill(0), Track.fill(0));
            assertEquals(width, cells[2].right());
            assertEquals(cells[0].right(), cells[1].x);
            assertEquals(cells[1].right(), cells[2].x);
        }
    }

    @Test
    void fixedRowsKeepExactOffsetsWithoutAllocatingOneCellPerRow() {
        VirtualHeightIndex large = new VirtualHeightIndex(Integer.MAX_VALUE, 22, false);
        assertEquals(47244640234L, large.total());
        PanelRows rows = new PanelRows(new PanelRect(2, 5, 81, 44), large, Long.MAX_VALUE);
        assertEquals(Integer.MAX_VALUE - 2, rows.first);
        assertEquals(Integer.MAX_VALUE, rows.end);
        assertEquals(rows.first, rows.hit(2, 5));
        assertEquals(rows.end - 1, rows.hit(2, 48));
        assertEquals(-1, rows.hit(2, 49));
        assertThrows(IllegalStateException.class, () -> large.measure(0, 7));
        PanelRows empty = PanelRows.centered(new PanelRect(0, 0, 10, 60), 0, 10, 0);
        assertEquals(-1, empty.hit(1, 1));
    }

    @Test
    void measuredRowsAgreeWithLinearReferenceEvenAfterRepeatedResize() {
        Random random = new Random(19);
        int[] reference = new int[511];
        Arrays.fill(reference, 20);
        VirtualHeightIndex heights = new VirtualHeightIndex(reference.length, 20, true);
        for (int n = 0; n < 1500; n++) {
            int i = random.nextInt(reference.length);
            reference[i] = 1 + random.nextInt(149);
            heights.measure(i, reference[i]);
        }
        long y = 0;
        for (int i = 0; i < reference.length; i++) {
            assertEquals(y, heights.offset(i));
            assertEquals(i, heights.at(y));
            y += reference[i];
            assertEquals(i, heights.at(y - 1));
        }
        assertEquals(y, heights.total());
        assertEquals(reference.length, heights.at(y));
        PanelRows visible = new PanelRows(new PanelRect(0, 0, 20, 72), heights, heights.offset(40) - 1);
        assertEquals(39, visible.first);
        assertEquals(1, visible.row(40).y);
        assertEquals(40, visible.hit(0, 1));
        assertThrows(IllegalArgumentException.class, () -> heights.measure(0, 0));
    }

    @Test
    void nestedClipsConstrainDrawingHoverAndTheTopmostClickTogether() {
        PanelWidgets child = widgets.within(new PanelRect(10, 5, 20, 30)).within(new PanelRect(1, 7, 16, 8));
        PanelRect wide = new PanelRect(0, 0, 40, 40);
        child.fill(wide, "accent");
        PanelRect r = canvas.fills.get(0);
        assertEquals(10, r.x);
        assertEquals(7, r.y);
        assertEquals(7, r.w);
        assertEquals(8, r.h);
        child.canvas.text("AB", 9, 8, 0);
        assertEquals(0, canvas.texts);
        child.target(wide, "under");
        child.target(new PanelRect(12, 6, 4, 20), "over");
        assertNull(input.click(12, 8));
        input.publish(model(false));
        assertTrue(child.over(wide));
        assertFalse(widgets.within(new PanelRect(32, 30, 3, 3)).over(wide));
        assertEquals("over", input.click(12, 8));
        assertEquals("under", input.click(11, 8));
        assertNull(input.click(17, 8));
        assertNull(input.click(10, 6));
        input.begin();
        assertNull(input.click(11, 8));
    }

    @Test
    void itemIdentityRequiresExplicitTargetAndOneCurrentUnobstructedFrame() {
        ConsoleModel frame = model(false);
        PanelWidgets child = widgets.within(new PanelRect(4, 4, 12, 12));
        child.itemTarget(new PanelRect(0, 0, 34, 30), null, "test");
        child.target(new PanelRect(7, 7, 3, 3), "block");
        input.publish(frame);
        ItemKey item = new ItemKey("test:alpha", 2);
        AtomicInteger reads = new AtomicInteger();
        java.util.function.Supplier<Optional<ItemKey>> source = () -> {
            reads.incrementAndGet();
            return Optional.of(item);
        };
        assertFalse(input.drop(frame, 1, 4, source).isPresent());
        assertFalse(input.drop(frame, 8, 8, source).isPresent());
        assertFalse(input.drop(model(false), 5, 5, source).isPresent());
        assertEquals(0, reads.get());
        PanelInput.Drop drop = input.drop(frame, 5, 5, source).get();
        assertEquals(item, drop.item);
        assertEquals("test", drop.target);
        assertFalse(input.drop(frame, 5, 5, source).isPresent());
        ConsoleModel modal = model(true);
        input.publish(modal);
        assertFalse(input.drop(modal, 5, 5, source).isPresent());
        assertEquals(1, reads.get());
    }

    @Test
    void hostCanOverrideDisplayTokensAndDeclineNativeSprites() {
        UiThemeTokens theme = new UiThemeTokens("custom", Collections.singletonMap("screen", 0xff334400),
            1, 1, 1, 2, 0);
        assertEquals(0xff334400, ConsoleThemes.resolve(theme, "screen"));
        PanelRect region = new PanelRect(3, 4, 20, 20);
        PanelWidgets clipped = widgets.within(region);
        ItemKey key = new ItemKey("sample:test", 4);
        clipped.item(region, key);
        assertEquals(key, canvas.item);
        assertTrue(canvas.fills.isEmpty());
        canvas.supported = false;
        clipped.item(region, key);
        assertFalse(canvas.fills.isEmpty());
        assertTrue(canvas.fills.stream().allMatch(region::encloses));
    }

    @Test
    void forestSupportsFocusFoldingAndAnchoredZoomInBothDirections() {
        int[] parents = new int[254];
        parents[0] = -1;
        for (int i = 1; i < parents.length; i++) parents[i] = i <= 35 ? i - 1 : i % 35;
        for (PanelTree.Direction direction : PanelTree.Direction.values()) {
            PanelTree tree = new PanelTree(parents, -1, new BitSet(), direction, 48, 21, 10, 8);
            assertEquals(36, direction == PanelTree.Direction.DOWN ? (tree.height + 8) / 29 : (tree.width + 10) / 58);
            for (int i = 0; i < parents.length; i++) {
                for (int j = 0; j < i; j++) assertTrue(tree.box(i).intersect(tree.box(j)).empty());
            }
            PanelRect window = new PanelRect(25, 35, 300, 170);
            PanelCamera camera = new PanelCamera(window).focus(tree.box(35));
            PanelCamera zoomed = camera.zoomAt(112, 97, 0.24);
            assertEquals(camera.localX(112), zoomed.localX(112), 1e-8);
            assertEquals(camera.localY(97), zoomed.localY(97), 1e-8);
            assertEquals(camera.project(tree.box(35)).x + 12, camera.pan(12, -8).project(tree.box(35)).x);
            List<Integer> visible = new ArrayList<>();
            tree.draw(widgets, camera, new PanelTree.Painter() {
                public void edge(PanelWidgets ui, int index, PanelRect p, PanelRect child) {}
                public void node(PanelWidgets ui, int index, PanelRect r) {
                    assertFalse(window.intersect(r).empty());
                    visible.add(index);
                    ui.fill(r, "panel");
                }
            });
            assertTrue(visible.contains(35));
            assertTrue(visible.size() < 30);
            assertTrue(canvas.fills.stream().allMatch(window::encloses));
            BitSet collapsed = new BitSet();
            collapsed.set(22);
            PanelTree local = new PanelTree(parents, 20, collapsed, direction, 48, 21, 10, 8);
            assertNull(local.box(19));
            assertNotNull(local.box(22));
            assertNull(local.box(23));
        }
    }

    @Test
    void clippingKeepsCrossingEdgesWhenBothNodesAreOffscreen() {
        PanelRect clip = new PanelRect(30, 30, 10, 10);
        PanelTree tree = new PanelTree(new int[] {-1, 0}, -1, new BitSet(), PanelTree.Direction.DOWN, 10, 10, 0, 50);
        tree.draw(widgets, new PanelCamera(clip).pan(0, -25), new PanelTree.Painter() {
            public void edge(PanelWidgets ui, int index, PanelRect p, PanelRect child) {
                ui.fill(new PanelRect(p.x, p.end(), 1, child.y - p.end()), "accent");
            }
            public void node(PanelWidgets ui, int index, PanelRect r) { fail("Invisible node"); }
        });
        assertEquals(1, canvas.fills.size());
        assertEquals(10, canvas.fills.get(0).h);
        assertTrue(clip.encloses(canvas.fills.get(0)));
    }

    @Test
    void aPageWithOnlyOneNodeDoesNotDrawEdgesToAnInvisibleBranch() {
        UiLayout layout = UiLayout.tree(
            UiLayout.Direction.DOWN, Arrays.asList(
                UiCell.label("a"), UiCell.label("b")), -1, 0);
        PluginLayout content = new PluginLayout();
        PanelRect window = new PanelRect(0, 0, 100, 48);
        assertEquals(2, content.pages(layout, window));
        content.draw(widgets, window, 0);
        assertTrue(canvas.fills.stream().allMatch(r -> r.end() <= 24), "connector without a drawn child");
    }

    @Test
    void indexedCullingAgreesWithExhaustiveProjectionAcrossInterleavedForests() {
        Random random = new Random(591);
        int[] parent = new int[777];
        for (int i = 0; i < parent.length; i++) parent[i] = i == 0 || random.nextInt(30) == 0 ? -1 : random.nextInt(i);
        for (PanelTree.Direction direction : PanelTree.Direction.values()) {
            for (int scenario = 0; scenario < 3; scenario++) {
                BitSet folded = new BitSet();
                if (scenario > 0) for (int i = 6; i < parent.length; i += 17) folded.set(i);
                PanelTree tree = new PanelTree(parent, scenario == 2 ? 1 : -1, folded, direction, 32, 18, 7, 11);
                for (int trial = 0; trial < 80; trial++) {
                    PanelRect window = new PanelRect(5, 9, 250, 114);
                    PanelCamera camera = new PanelCamera(window).pan(-random.nextInt(tree.width), -random.nextInt(tree.height))
                        .zoomAt(80, 60, 0.15 + random.nextDouble() * 1.9);
                    BitSet nodes = new BitSet(), edges = new BitSet();
                    tree.draw(widgets, camera, new PanelTree.Painter() {
                        public void edge(PanelWidgets ui, int i, PanelRect p, PanelRect r) { edges.set(i); }
                        public void node(PanelWidgets ui, int i, PanelRect r) { nodes.set(i); }
                    });
                    BitSet allNodes = new BitSet(), allEdges = new BitSet();
                    for (int i = 0; i < parent.length; i++) {
                        PanelRect r = tree.box(i);
                        if (r == null) continue;
                        if (!camera.project(r).intersect(window).empty()) allNodes.set(i);
                        if (tree.parent(i) < 0) continue;
                        PanelRect p = tree.box(tree.parent(i));
                        if (Math.max(p.right(), r.right()) > camera.localX(window.x)
                            && Math.min(p.x, r.x) < camera.localX(window.right())
                            && Math.max(p.end(), r.end()) > camera.localY(window.y)
                            && Math.min(p.y, r.y) < camera.localY(window.end())) allEdges.set(i);
                    }
                    assertEquals(allNodes, nodes);
                    assertEquals(allEdges, edges);
                }
            }
        }
    }

    @Test
    void deepChainIsIterativeAndRejectsInvalidEdges() {
        int[] parents = new int[50000];
        for (int i = 0; i < parents.length; i++) parents[i] = i - 1;
        PanelTree chain = new PanelTree(parents, -1, new BitSet(), PanelTree.Direction.DOWN, 10, 8, 0, 1);
        assertEquals(449999, chain.height);
        assertThrows(IllegalArgumentException.class, () ->
            new PanelTree(new int[] {1, 0}, -1, new BitSet(), PanelTree.Direction.DOWN, 10, 8, 0, 1));
    }

    private ConsoleModel model(boolean modal) {
        ConsoleModel.State state = new ConsoleModel.State();
        state.session = new SessionId("sample");
        state.confirm = modal ? "reset" : "";
        return new ConsoleModel(state);
    }

    private static final class Canvas implements PanelCanvas {
        final List<PanelRect> fills = new ArrayList<>();
        int texts;
        boolean supported = true;
        ItemKey item;
        public void fill(int x, int y, int w, int h, int color) { fills.add(new PanelRect(x, y, w, h)); }
        public void text(String value, int x, int y, int color) { texts++; }
        public int width(String value) { return value.length() * 6; }
        public int lineHeight() { return 7; }
        public boolean item(ItemKey key, int x, int y, int size) { item = key; return supported; }
    }
}
