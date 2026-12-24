package com.gtnhflow.platform.ui;

import net.minecraft.client.gui.GuiScreen;

import org.lwjgl.input.Mouse;

final class FlowScreen extends GuiScreen {
    private final FlowConsole console;
    private final ScreenKeys keys;
    private final ConsoleRenderer renderer = new ConsoleRenderer();
    private ConsoleModel drawn;

    FlowScreen(FlowConsole console, ScreenKeys keys) {
        this.console = console;
        this.keys = keys;
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    @Override
    public void initGui() {
        drawn = null; // No hit testing against the old resolution.
    }

    @Override
    public void drawScreen(int x, int y, float partialTick) {
        if (!console.isOpen()) return;
        try (GameCanvas canvas = new GameCanvas(mc.fontRenderer)) {
            ConsoleModel model = console.model();
            renderer.draw(canvas, model, width, height, x, y);
            drawn = model;
        } catch (RuntimeException | LinkageError failure) {
            console.reportFailure("CONSOLE_DRAW_FAILED", failure);
            console.close();
        }
    }

    @Override
    protected void mouseClicked(int x, int y, int button) {
        if (button == 0 && drawn != null) send(renderer.hit(x, y), drawn);
    }

    @Override
    public void handleMouseInput() {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel != 0 && drawn != null && drawn.confirm.isEmpty()) {
            send(ScreenKeys.scroll(drawn.page, wheel > 0), drawn);
        }
    }

    @Override
    protected void keyTyped(char typed, int key) {
        ConsoleModel model = console.model();
        String action = keys.shortcut(model.page, !model.confirm.isEmpty(), key, isShiftKeyDown());
        send(action, null);
    }

    private void send(String action, ConsoleModel frame) {
        if (mc.currentScreen != this || !console.isOpen()) return;
        if (keys.stopHeld()) {
            action = "stop";
        }
        if (action == null || action.isEmpty()) return;
        if ("stop".equals(action) && console.model().stopped && console.model().confirm.isEmpty()) return;
        if (frame == null || "stop".equals(action)) console.dispatch(action);
        else console.dispatch(action, frame);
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
        drawn = null;
        if (console.isOpen()) console.close();
    }
}
