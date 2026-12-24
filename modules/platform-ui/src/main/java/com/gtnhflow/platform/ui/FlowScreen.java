package com.gtnhflow.platform.ui;

import net.minecraft.client.gui.GuiScreen;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import com.gtnhflow.platform.ui.adapter.ClientUiLibraries;

final class FlowScreen extends GuiScreen {
    private final FlowConsole console;
    private final ScreenKeys keys;
    private final ConsoleRenderer renderer = new ConsoleRenderer();
    private final ClientUiLibraries libraries;
    private final ViewerRails rails;
    private ConsoleModel drawn;
    private TreeViewport panning;
    private int lastX, lastY;

    FlowScreen(FlowConsole console, ScreenKeys keys) {
        this.console = console;
        this.keys = keys;
        this.libraries = new ClientUiLibraries(console::reportFailure);
        this.rails = new ViewerRails(libraries, renderer, console);
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    @Override
    public void initGui() {
        renderer.drag().clear();
        rails.resize();
        panning = null;
        drawn = null; // No hit testing against the old resolution.
    }

    @Override
    public void drawScreen(int x, int y, float partialTick) {
        if (!console.isOpen()) return;
        try (GameCanvas canvas = new GameCanvas(mc.fontRenderer, libraries)) {
            ConsoleModel model = console.model();
            renderer.draw(canvas, model, width, height, x, y);
            if (panning != renderer.tree() || model.stopped || !model.confirm.isEmpty()) panning = null;
            canvas.flush();
            rails.draw(model, width, height, x, y);
            drawn = model;
        } catch (RuntimeException | LinkageError failure) {
            console.reportFailure("CONSOLE_DRAW_FAILED", failure);
            console.close();
        }
    }

    @Override
    protected void mouseClicked(int x, int y, int button) {
        if (mc.currentScreen != this || !console.isOpen()) return;
        if (keys.stopHeld() || button == 0 && drawn != null && "stop".equals(renderer.hit(x, y))) {
            send("stop", null);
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
                boolean isolate = isShiftKeyDown();
                if (tree.branch(x, y, isolate)) treeChanged(isolate ? "focus" : "fold");
            }
            return;
        }
        if (button != 0 || rails.press(x, y)) return;
        String action = renderer.hit(x, y);
        if (action != null && action.startsWith("drag:")) {
            renderer.drag().start(action, drawn, x, y, width, height);
        } else send(action, drawn);
    }

    private TreeViewport activeTree() {
        return drawn != null && drawn.samePluginView(console.model()) ? renderer.tree() : null;
    }

    private void treeChanged(String gesture) {
        // Projected targets from the last render must not accept input after a transform.
        drawn = null;
        rails.resize();
        console.treeAction(gesture);
    }

    @Override
    protected void mouseClickMove(int x, int y, int button, long held) {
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

    @Override
    protected void mouseMovedOrUp(int x, int y, int button) {
        if (mc.currentScreen != this || !console.isOpen()) {
            renderer.drag().clear();
            rails.reset();
            return;
        }
        if (button == 2 && panning != null) {
            if (keys.stopHeld()) send("stop", null);
            else if (panning == activeTree()) {
                panning.pan(x - lastX, y - lastY);
                treeChanged("pan");
            }
            panning = null;
            return;
        }
        if (button == 0 && rails.dragging()) {
            if (keys.stopHeld()) send("stop", null);
            else {
                rails.release(x, y);
                drawn = null;
            }
            return;
        }
        if (button == 0 && renderer.drag().active()) {
            renderer.drag().move(x, y, width);
            send(renderer.drag().finish(), drawn);
            drawn = null;
        }
    }

    @Override
    public void handleMouseInput() {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel != 0 && !renderer.drag().active() && drawn != null && drawn.confirm.isEmpty()) {
            int x = Mouse.getEventX() * width / mc.displayWidth;
            int y = height - Mouse.getEventY() * height / mc.displayHeight - 1;
            if (keys.stopHeld()) {
                send("stop", null);
                return;
            }
            if (panning != null || rails.scroll(x, y, wheel > 0)) return;
            TreeViewport tree = activeTree();
            if (tree != null && tree.contains(x, y)) {
                tree.zoom(x, y, wheel > 0);
                treeChanged("zoom");
                return;
            }
            send(ScreenKeys.scroll(drawn.page, wheel > 0), drawn);
        }
    }

    @Override
    protected void keyTyped(char typed, int key) {
        if (renderer.drag().active()) {
            renderer.drag().clear();
            drawn = null;
        }
        ConsoleModel model = console.model();
        String action = keys.shortcut(model.page, !model.confirm.isEmpty(), key, isShiftKeyDown());
        if (action == null && key == Keyboard.KEY_HOME && !keys.stopHeld() && !rails.dragging()
            && panning == null && activeTree() != null) {
            renderer.tree().reset();
            treeChanged("reset");
            return;
        }
        if (rails.dragging() && "close".equals(action) && !keys.stopHeld()) {
            rails.reset();
            console.cancelDrop("escape");
            return;
        }
        send(action, null);
    }

    private void send(String action, ConsoleModel frame) {
        if (mc.currentScreen != this || !console.isOpen()) return;
        if (keys.stopHeld()) {
            action = "stop";
        }
        if (action == null || action.isEmpty()) return;
        if ("stop".equals(action) && console.model().stopped && console.model().confirm.isEmpty()) return;
        renderer.drag().clear();
        panning = null;
        if (rails.dragging()) rails.reset();
        if (frame == null || "stop".equals(action)) console.dispatch(action);
        else console.dispatch(action, frame);
        drawn = null;
        updateScreen();
    }

    @Override
    public void updateScreen() {
        // During disconnect Minecraft can temporarily have a world but no player.
        if (!console.isOpen() && mc.currentScreen == this && (mc.theWorld == null || mc.thePlayer != null)) {
            mc.displayGuiScreen(null);
        }
    }

    @Override
    public void onGuiClosed() {
        renderer.drag().clear();
        panning = null;
        drawn = null;
        rails.reset();
        if (console.isOpen()) console.close();
    }
}
