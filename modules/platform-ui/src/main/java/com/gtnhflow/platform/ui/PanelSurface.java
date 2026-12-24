package com.gtnhflow.platform.ui;

import com.gtnhflow.platform.ui.adapter.ViewerSource;

/** Optional input and drawing adapter. Owns no window, event binding or game state. */
final class PanelSurface {
    private final UiHost host;
    private final PanelRenderer renderer = new PanelRenderer();
    private final ViewerRails rails;
    private int width, height;
    private PanelFrame drawn;
    private TreeViewport panning;
    private int lastX, lastY;

    PanelSurface(UiHost host, ViewerSource source) {
        this.host = host;
        rails = new ViewerRails(source, renderer, host);
    }

    void reset() {
        renderer.drag().clear();
        rails.reset();
        panning = null;
        drawn = null;
    }

    void draw(PanelCanvas canvas, int width, int height, int x, int y) {
        if (this.width != width || this.height != height) {
            renderer.drag().clear();
            rails.resize();
            panning = null;
            this.width = width;
            this.height = height;
        }
        drawn = null;
        try {
            host.refresh();
            PanelFrame frame = host.model();
            renderer.draw(canvas, frame, width, height, x, y);
            if (panning != renderer.tree() || frame.stopped || frame.modal) panning = null;
            if (frame.entry == null) {
                reset();
                return;
            }
            canvas.flush();
            rails.draw(frame, width, height, x, y);
            if (frame.samePluginView(host.model())) drawn = frame;
        } catch (RuntimeException | LinkageError failure) {
            reset();
            host.reportFailure("PANEL_DRAW_FAILED", failure);
        }
    }

    void press(int x, int y, int button, boolean shift) {
        if (drawn == null || rails.dragging() || renderer.drag().active() || panning != null) return;
        if (button == 1 || button == 2) {
            TreeViewport tree = activeTree();
            if (tree == null || !tree.contains(x, y)) return;
            if (button == 2) {
                panning = tree;
                lastX = x;
                lastY = y;
            } else {
                if (tree.branch(x, y, shift)) treeChanged(shift ? "focus" : "fold");
            }
            return;
        }
        if (button != 0 || rails.press(x, y)) return;
        String action = renderer.hit(x, y);
        if (action != null && action.startsWith("drag:")) {
            renderer.drag().start(action, drawn, x, y, width, height);
        } else send(action);
    }

    private TreeViewport activeTree() {
        return drawn != null && drawn.samePluginView(host.model()) ? renderer.tree() : null;
    }

    private void treeChanged(String gesture) {
        // Projected targets from the last render must not accept input after a transform.
        drawn = null;
        rails.resize();
        host.treeAction(gesture);
    }

    void move(int x, int y, int button) {
        if (button == 2 && panning != null) {
            if (panning != activeTree()) {
                panning = null;
                return;
            }
            panning.pan(x - lastX, y - lastY);
            lastX = x;
            lastY = y;
        }
        if (button == 0 && renderer.drag().active()) renderer.drag().move(x, y, width);
    }

    void release(int x, int y, int button) {
        if (button == 2 && panning != null) {
            if (panning == activeTree()) {
                panning.pan(x - lastX, y - lastY);
                treeChanged("pan");
            }
            panning = null;
            return;
        }
        if (button == 0 && rails.dragging()) {
            rails.release(x, y);
            drawn = null;
            return;
        }
        if (button == 0 && renderer.drag().active()) {
            renderer.drag().move(x, y, width);
            send(renderer.drag().finish());
            drawn = null;
        }
    }

    void scroll(int x, int y, boolean up) {
        if (renderer.drag().active() || drawn == null || panning != null || rails.scroll(x, y, up)) return;
        TreeViewport tree = activeTree();
        if (tree != null && tree.contains(x, y)) {
            tree.zoom(x, y, up);
            treeChanged("zoom");
        }
    }

    void resetTree() {
        if (rails.dragging() || panning != null || renderer.drag().active() || activeTree() == null) return;
        renderer.tree().reset();
        treeChanged("reset");
    }

    private void send(String action) {
        if (action == null || drawn == null) return;
        host.dispatch(action, drawn);
        drawn = null;
    }
}
