package com.gtnhflow.platform.ui;

import java.util.function.Consumer;
import java.util.function.IntSupplier;

import net.minecraft.client.gui.GuiScreen;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import com.gtnhflow.platform.ui.adapter.ClientUiLibraries;

/** Vanilla foreground screen. Does not open, own or close any player container. */
final class FlowScreen extends GuiScreen {
    private final Desk desk;
    private final ClientUiLibraries libraries;
    private final PanelSurface surface;
    private final IntSupplier toggle;
    private final Consumer<PlayerTool> beginSelection;

    FlowScreen(Desk desk, IntSupplier toggle, Consumer<PlayerTool> beginSelection) {
        this.desk = desk;
        this.toggle = toggle;
        this.beginSelection = beginSelection;
        libraries = new ClientUiLibraries(desk.host::reportFailure);
        surface = new PanelSurface(desk.host, libraries, desk);
    }

    @Override public boolean doesGuiPauseGame() { return false; }
    @Override public void initGui() { surface.reset(); }

    @Override public void drawScreen(int x, int y, float partialTick) {
        if (!desk.valid() || desk.closing) return;
        try (GameCanvas canvas = new GameCanvas(mc.fontRenderer, libraries)) {
            surface.draw(canvas, width, height, x, y);
        } catch (RuntimeException | LinkageError failed) {
            if (!desk.closing) desk.host.reportFailure("DISPLAY_FAILED", failed);
            desk.closing = true;
        }
    }

    private boolean current() { return mc.currentScreen == this && desk.valid() && !desk.closing; }

    @Override protected void mouseClicked(int x, int y, int button) {
        if (current()) surface.press(x, y, button, isShiftKeyDown());
        updateScreen();
    }

    @Override protected void mouseClickMove(int x, int y, int button, long held) {
        if (current()) surface.move(x, y, button);
    }

    @Override protected void mouseMovedOrUp(int x, int y, int button) {
        if (current()) surface.release(x, y, button);
    }

    @Override public void handleMouseInput() {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (current() && wheel != 0) surface.scroll(Mouse.getEventX() * width / mc.displayWidth,
            height - Mouse.getEventY() * height / mc.displayHeight - 1, wheel > 0);
    }

    @Override protected void keyTyped(char c, int key) {
        if (!current()) return;
        if (key == Keyboard.KEY_ESCAPE) {
            if (!Keyboard.isRepeatEvent()) desk.pauseAll(true);
        } else if (key == Keyboard.KEY_TAB) surface.focus(isShiftKeyDown() ? -1 : 1);
        else if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
            if (!Keyboard.isRepeatEvent()) surface.activate();
        } else if (desk.editor.editing()) {
            surface.type(c, key == Keyboard.KEY_BACK);
        } else if (!Keyboard.isRepeatEvent()) {
            if (key == Keyboard.KEY_SPACE) surface.activate();
            else if (key == Keyboard.KEY_HOME) surface.resetTree();
            else if (key != Keyboard.KEY_NONE && key == toggle.getAsInt()) desk.closing = true;
            else if (isCtrlKeyDown() && desk.overlay == Desk.Overlay.NONE) {
                PanelFrame frame = desk.host.model();
                if (key == Keyboard.KEY_L) {
                    surface.reset();
                    desk.host.appearance(!frame.day, frame.hud);
                }
            }
        }
        updateScreen();
    }

    @Override public void updateScreen() {
        if ((!desk.valid() || desk.closing) && mc.currentScreen == this && (mc.theWorld == null || mc.thePlayer != null)) {
            PlayerTool selected = desk.valid() ? desk.picking : null;
            mc.displayGuiScreen(null);
            if (mc.currentScreen == this) {
                // A Forge listener declined the transition. Stay interactive and cancel any pending gesture.
                desk.closing = false;
                desk.picking = null;
                surface.reset();
            } else if (selected != null && mc.currentScreen == null) beginSelection.accept(selected);
        }
    }

    @Override public void onGuiClosed() {
        surface.reset();
        desk.close();
    }
}
