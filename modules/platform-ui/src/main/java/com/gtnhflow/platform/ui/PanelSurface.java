package com.gtnhflow.platform.ui;

import com.gtnhflow.platform.ui.adapter.ViewerSource;

/** Optional input and drawing adapter. Owns no window, event binding or game state. */
final class PanelSurface {
    private final UiHost host;
    private final PanelRenderer renderer = new PanelRenderer();
    private final ViewerRails rails;
    private final Desk desk;
    private int width, height;
    private PanelFrame drawn;
    private TreeViewport panning;
    private int lastX, lastY;

    PanelSurface(UiHost host, ViewerSource source) {
        this(host, source, null);
    }

    PanelSurface(UiHost host, ViewerSource source, Desk desk) {
        this.host = host;
        this.desk = desk;
        rails = new ViewerRails(source, renderer, host);
    }

    void reset() {
        if (desk != null) desk.input.reset();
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
            if (desk != null) {
                if (!desk.valid()) return;
                desk.sample();
            }
            host.refresh();
            PanelFrame frame = host.model();
            renderer.draw(canvas, frame, width, height, x, y, desk);
            if (panning != renderer.tree() || frame.stopped || frame.modal) panning = null;
            if (desk == null && frame.entry == null) {
                reset();
                return;
            }
            canvas.flush();
            rails.draw(frame, width, height, x, y, desk == null ? null : canvas);
            if (desk != null ? desk.valid() && frame == host.model() : frame.samePluginView(host.model())) drawn = frame;
        } catch (RuntimeException | LinkageError failure) {
            reset();
            host.reportFailure("PANEL_DRAW_FAILED", failure);
            if (desk != null) {
                desk.closing = true;
                throw failure;
            }
        }
    }

    void press(int x, int y, int button, boolean shift) {
        if (desk != null && button == 0 && drawn != null && "pauseAll".equals(renderer.hit(x, y))) {
            reset();
            desk.pauseAll(false);
            return;
        }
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
        if (desk != null) {
            desk.input.select(action, false);
            if (action == null) desk.editor.blur();
        }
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
        } else if (desk != null && desk.input.scroll(x, y, up)) {
            drawn = null;
        }
    }

    void focus(int delta) {
        if (desk == null || drawn == null || rails.dragging() || renderer.drag().active()) return;
        desk.editor.blur();
        desk.input.moveFocus(delta);
    }

    void activate() {
        if (desk == null || drawn == null || rails.dragging() || renderer.drag().active()) return;
        if (desk.editor.editing()) {
            if (desk.editor.editing("search")) desk.editor.blur();
            else {
                desk.editor.applyEdit(desk, drawn);
                drawn = null;
            }
        }
        else send(desk.input.focus());
    }

    void type(char c, boolean backspace) {
        if (desk == null || !desk.editor.editing() || desk.overlay != Desk.Overlay.NONE) return;
        desk.editor.type(c, backspace);
        if (desk.editor.editing("search")) drawn = null;
    }

    void resetTree() {
        if (rails.dragging() || panning != null || renderer.drag().active() || activeTree() == null) return;
        renderer.tree().reset();
        treeChanged("reset");
    }

    private void send(String action) {
        if (action == null || drawn == null) return;
        if (desk == null) host.dispatch(action, drawn);
        else desk.action(action, drawn);
        drawn = null;
    }
}
