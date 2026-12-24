package com.gtnhflow.platform.ui;

import net.minecraft.client.gui.GuiScreen;

import org.lwjgl.input.Mouse;

import com.gtnhflow.platform.ui.adapter.ClientUiLibraries;

final class FlowScreen extends GuiScreen {
    private final FlowConsole console;
    private final ScreenKeys keys;
    private final ConsoleRenderer renderer = new ConsoleRenderer();
    private final ClientUiLibraries libraries;
    private final ViewerRails rails;
    private ConsoleModel drawn;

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
        rails.reset();
        drawn = null; // No hit testing against the old resolution.
    }

    @Override
    public void drawScreen(int x, int y, float partialTick) {
        if (!console.isOpen()) return;
        try (GameCanvas canvas = new GameCanvas(mc.fontRenderer, libraries)) {
            ConsoleModel model = console.model();
            renderer.draw(canvas, model, width, height, x, y);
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
        if (mc.currentScreen != this || !console.isOpen() || button != 0 || drawn == null) return;
        if (!keys.stopHeld() && rails.press(x, y)) return;
        String action = renderer.hit(x, y);
        if (action != null && action.startsWith("drag:") && !keys.stopHeld()) {
            renderer.drag().start(action, drawn, x, y, width, height);
        } else send(action, drawn);
    }

    @Override
    protected void mouseClickMove(int x, int y, int button, long held) {
        if (button == 0 && renderer.drag().active()) renderer.drag().move(x, y, width);
    }

    @Override
    protected void mouseMovedOrUp(int x, int y, int button) {
        if (mc.currentScreen != this || !console.isOpen()) {
            renderer.drag().clear();
            rails.reset();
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
        }
    }

    @Override
    public void handleMouseInput() {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel != 0 && !renderer.drag().active() && drawn != null && drawn.confirm.isEmpty()) {
            int x = Mouse.getEventX() * width / mc.displayWidth;
            int y = height - Mouse.getEventY() * height / mc.displayHeight - 1;
            if (!keys.stopHeld() && rails.scroll(x, y, wheel > 0)) return;
            send(ScreenKeys.scroll(drawn.page, wheel > 0), drawn);
        }
    }

    @Override
    protected void keyTyped(char typed, int key) {
        renderer.drag().clear();
        ConsoleModel model = console.model();
        String action = keys.shortcut(model.page, !model.confirm.isEmpty(), key, isShiftKeyDown());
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
        drawn = null;
        rails.reset();
        if (console.isOpen()) console.close();
    }
}
