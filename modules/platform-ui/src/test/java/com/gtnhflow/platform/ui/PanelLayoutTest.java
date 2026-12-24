package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

final class PanelLayoutTest {
    private final PanelRenderer renderer = new PanelRenderer();

    @Test
    void unmountedHostDrawsNothingAndHasNoInputSurface() {
        PanelCanvas canvas = new PanelCanvas() {
            public void fill(int x, int y, int w, int h, int color) { fail("Unexpected fill"); }
            public void text(String value, int x, int y, int color) { fail("Unexpected text"); }
            public int width(String value) { return value.length(); }
            public int lineHeight() { return 9; }
        };
        renderer.draw(canvas, new TestUiServices().host().model(), 640, 360, 0, 0);
        assertNull(renderer.hit(50, 50));
        assertFalse(renderer.acceptsDrops());
        assertNull(renderer.tree());
    }

    @Test
    void paneBoundsStayInsideTheViewportAcrossResizeAndExtremePreferences() {
        for (int width : new int[] {320, 400, 480, 512, 640, 854, 1920}) {
            for (int percent : new int[] {1, 10, 45, 60, 85}) {
                PanelPreferences p = PanelPreferences.DEFAULT.resize("left", percent)
                    .resize("right", percent).resize("lower", percent);
                PanelLayout layout = new PanelLayout(width, 240, p);
                assertTrue(layout.frame.encloses(layout.page));
                for (PanelRect pane : Arrays.asList(layout.left, layout.middle, layout.right, layout.bottom)) {
                    assertTrue(layout.page.encloses(pane));
                }
                assertEquals(layout.right.right(), layout.page.right());
                assertEquals(layout.middle.right(), layout.rightEdge.x);
                assertEquals(layout.lowerEdge.end(), layout.bottom.y);
                assertTrue(layout.middle.w >= 145);
            }
        }
    }

    @Test
    void dragPreviewIsIndependentUntilOneReleaseAndCannotSurviveLockOrRemount() {
        PanelFrame.State s = new PanelFrame.State();
        PanelFrame frame = new PanelFrame(s);
        PanelDrag drag = renderer.drag();
        PanelLayout base = drag.layout(frame, 640, 360);
        for (String side : Arrays.asList("left", "right", "lower", "east", "west")) {
            PanelRect r = base.edge(side);
            String command = "drag:" + side;
            drag.start(command, frame, r.x, r.y, 640, 360);
            drag.move(r.x + 21, r.y + 24, 640);
            assertTrue(drag.active(side));
            PanelLayout moved = drag.layout(frame, 640, 360);
            assertTrue(r.x != moved.edge(side).x || r.y != moved.edge(side).y);
            assertTrue(drag.finish().startsWith("split:" + side + ":"));
            assertNull(drag.finish());
        }
        drag.start("drag:left", frame, 30, 10, 640, 360);
        s.generation++;
        drag.layout(new PanelFrame(s), 640, 360);
        assertFalse(drag.active());
        s.layout = s.layout.toggleLock();
        drag.start("drag:left", new PanelFrame(s), 30, 10, 640, 360);
        assertFalse(drag.active());
    }

    @Test
    void changesInViewportAndMinimumBoundsDoNotCommitPhantomMovement() {
        PanelFrame frame = new PanelFrame(new PanelFrame.State());
        PanelDrag drag = renderer.drag();
        PanelLayout layout = drag.layout(frame, 640, 360);
        PanelRect edge = layout.leftEdge;
        drag.start("drag:left", frame, edge.x, edge.y, 640, 360);
        drag.move(edge.x + 18, edge.y, 640);
        drag.layout(frame, 800, 450);
        assertNull(drag.finish(), "resizing while captured");
        PanelRect outside = layout.westEdge;
        drag.start("drag:west", frame, outside.x, outside.y, 640, 360);
        drag.move(outside.x + 1, outside.y, 640);
        PanelLayout preview = drag.layout(frame, 640, 360);
        assertTrue(preview.frame.x >= layout.frame.x, "rightward movement moved the panel left");
    }

    @Test
    void reservedMarginsEitherCloseOrFitAnEntireSourceCell() {
        for (int width : new int[] {320, 340, 420, 800, 1800}) {
            for (int percent = 1; percent <= 35; percent++) {
                PanelPreferences p = PanelPreferences.DEFAULT.resize("west", percent).resize("east", percent);
                PanelLayout layout = new PanelLayout(width, 240, p, true);
                assertTrue(layout.frame.x == 0 || layout.frame.x >= 18);
                assertTrue(width - layout.frame.right() == 0 || width - layout.frame.right() >= 18);
                assertTrue(layout.frame.w >= 280);
            }
        }
    }
}
