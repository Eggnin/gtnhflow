package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.ui.UiCell;
import com.gtnhflow.api.publicapi.ui.UiLayout;
import com.gtnhflow.platform.ui.adapter.GraphProjection;
import com.gtnhflow.platform.ui.adapter.WidgetLayout.Pages;

class EmbeddedWidgetsTest implements PanelCanvas {
    private final List<String> labels = new ArrayList<>();
    private final List<PanelRect> fills = new ArrayList<>();
    private final List<Integer> colors = new ArrayList<>();
    private final List<PanelWidgets.Target> targets = new ArrayList<>();

    private PanelWidgets widgets(int x, int y) {
        return new PanelWidgets(this, ConsoleThemes.byId("alloy"), targets, x, y);
    }

    @Test
    void textWrapsWordsAndKeepsCodePointsWholeEvenOnNarrowButtons() {
        PanelWidgets ui = widgets(3, 2);
        ui.controls.wrap("one two \ud83c\udf10中", 4, labels::add);
        assertEquals(Arrays.asList("one", "two", "\ud83c\udf10中"), labels);
        labels.clear();
        ui.label(new PanelRect(0, 0, 5, 10), "a\ud83c\udf10bcdef", "ink");
        assertEquals(Collections.singletonList("a\ud83c\udf10..."), labels);
        assertEquals("a\ud83c\udf10bcdef", ui.hint);
        ui.button(new PanelRect(0, 0, 30, 12), "A\u00a7b\nZ", null);
        assertEquals("A?b Z", labels.get(1));
        assertTrue(targets.isEmpty());
    }

    @Test
    void clippedButtonCannotHoverOrActivateOutsideItsVisibleBounds() {
        PanelRect area = new PanelRect(0, 0, 50, 20);
        PanelRect clip = new PanelRect(10, 0, 20, 20);
        PanelWidgets ui = widgets(30, 10).within(clip);
        ui.button(area, "ok", "select");
        assertTrue(colors.contains(ui.color("tile")));
        assertFalse(colors.contains(ui.color("high")));
        assertTrue(targets.get(0).bounds.contains(29, 10));
        assertFalse(targets.get(0).bounds.contains(30, 10));
        colors.clear();
        widgets(29, 10).within(clip).button(area, "ok", "select");
        assertTrue(colors.contains(ui.color("high")));
    }

    @Test
    void progressClampsAtBothEndsAndRespectsTheTheme() {
        PanelWidgets ui = widgets(0, 0);
        for (int used : new int[] {-1, 0, 1, 4, 7}) {
            fills.clear();
            colors.clear();
            ui.meter(new PanelRect(0, 0, 45, 14), used, 4, "accent");
            int fill = colors.indexOf(ui.color("accent"));
            if (used <= 0) assertEquals(-1, fill);
            else assertEquals(used == 1 ? 11 : 41, fills.get(fill).w);
        }
        colors.clear();
        ui.meter(new PanelRect(0, 0, 45, 14), 4, 0, "accent");
        assertFalse(colors.contains(ui.color("accent")));
    }

    @Test
    void realizedWindowExcludesOverscanAndNeverRepeatsThePreviousPage() {
        PanelRect area = new PanelRect(3, 4, 251, 50);
        Pages pages = new Pages(area, Integer.MAX_VALUE, 3, 82, 24, 2);
        List<Integer> indices = new ArrayList<>();
        pages.draw(area, 10000000, (i, r) -> {
            assertTrue(area.encloses(r));
            indices.add(i);
        });
        assertEquals(Arrays.asList(60000000, 60000001, 60000002, 60000003, 60000004, 60000005), indices);
        indices.clear();
        pages.draw(area, pages.count() - 1, (i, r) -> {
            assertEquals(area.y, r.y);
            indices.add(i);
        });
        assertEquals(Collections.singletonList(Integer.MAX_VALUE - 1), indices);
    }

    @Test
    void largeGridOnlyPaintsTheLastDeclaredCellsAndReflowsToOneColumn() {
        List<UiCell> cells = Collections.nCopies(100000, UiCell.label("item"));
        UiLayout layout = UiLayout.grid(3, cells);
        PluginLayout content = new PluginLayout();
        PanelRect area = new PanelRect(0, 0, 252, 50);
        assertEquals(16667, content.pages(layout, area));
        content.draw(widgets(0, 0), area, 16666);
        assertEquals(4, labels.size());
        labels.clear();
        PanelRect narrow = new PanelRect(0, 0, 90, 50);
        assertEquals(50000, content.pages(layout, narrow));
        content.draw(widgets(0, 0), narrow, 0);
        assertEquals(2, labels.size());
        assertTrue(fills.stream().allMatch(area::encloses));
    }

    @Test
    void graphClipsBothWireDirectionsBeforeSteppingAcrossDistantPorts() {
        GraphProjection graph = new GraphProjection(0, 0, 1);
        PanelRect clip = new PanelRect(0, 0, 32, 32);
        graph.connect(this, clip, new PanelRect(-1000000, -8, 84, 24),
            new PanelRect(999948, 24, 84, 24), true, 1);
        assertFalse(fills.isEmpty());
        assertTrue(fills.size() < 100);
        assertTrue(fills.stream().allMatch(clip::encloses));
        fills.clear();
        graph.connect(this, clip, new PanelRect(-72, -1000000, 84, 24),
            new PanelRect(20, 1000008, 84, 24), false, 1);
        assertFalse(fills.isEmpty());
        assertTrue(fills.size() < 100);
        assertTrue(fills.stream().allMatch(clip::encloses));
    }

    @Test
    void extremeZoomPreservesTheAnchorAndTheOriginalSnapshot() {
        PanelCamera start = new PanelCamera(new PanelRect(10, 20, 80, 40)).pan(-2000000, 123);
        PanelCamera zoomed = start.zoomAt(32, 45, 7);
        assertEquals(2.5, zoomed.scale);
        assertEquals(1, start.scale);
        assertEquals(start.localX(32), zoomed.localX(32), 1e-8);
        PanelCamera small = zoomed.zoomAt(32, 45, 0.01);
        assertEquals(0.125, small.scale);
        assertEquals(start.localY(45), small.localY(45), 1e-8);
    }

    public void fill(int x, int y, int w, int h, int color) {
        fills.add(new PanelRect(x, y, w, h));
        colors.add(color);
    }

    public void text(String value, int x, int y, int color) { labels.add(value); }
    public int width(String value) {
        if (!value.isEmpty()) assertFalse(Character.isHighSurrogate(value.charAt(value.length() - 1)));
        return value.codePointCount(0, value.length());
    }
    public int lineHeight() { return 9; }
}
