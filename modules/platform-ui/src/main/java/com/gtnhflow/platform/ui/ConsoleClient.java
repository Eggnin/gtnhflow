package com.gtnhflow.platform.ui;

import java.io.File;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.logging.Logger;

import net.minecraft.client.Minecraft;

import org.lwjgl.input.Keyboard;

/** Client-thread bridge. The bootstrap owns input events and ticks. */
public final class ConsoleClient {
    private final FlowConsole console;
    private final ScreenKeys keys;
    private FlowScreen screen;
    private boolean hudFailed;

    public ConsoleClient(FlowConsole console) {
        this(console, () -> Keyboard.KEY_END);
    }

    public ConsoleClient(FlowConsole console, IntSupplier emergencyKey) {
        this(console, emergencyKey, () -> Keyboard.KEY_G, () -> Keyboard.KEY_R);
    }

    public ConsoleClient(FlowConsole console, IntSupplier emergencyKey, IntSupplier panelKey,
        IntSupplier restrictionsKey) {
        this.console = console;
        this.keys = new ScreenKeys(emergencyKey, panelKey, restrictionsKey);
    }

    public void open(boolean restrictions) {
        Minecraft game = Minecraft.getMinecraft();
        if (game.currentScreen != null || game.theWorld == null || game.thePlayer == null) return;
        console.open(restrictions);
        if (!console.isOpen()) return;
        screen = new FlowScreen(console, keys);
        game.displayGuiScreen(screen);
        // A Forge listener may cancel or replace the screen during GuiOpenEvent.
        if (game.currentScreen != screen) {
            console.close();
            screen = null;
        }
    }

    public void sessionChanged() {
        console.sessionChanged();
        hudFailed = false;
        if (screen != null && Minecraft.getMinecraft().currentScreen == screen) screen.updateScreen();
        screen = null;
    }

    public void drawHud(int width, int height) {
        Minecraft game = Minecraft.getMinecraft();
        if (hudFailed || game.currentScreen != null || game.thePlayer == null || game.theWorld == null
            || game.gameSettings.hideGUI || game.gameSettings.showDebugInfo) return;
        try {
            ConsoleModel model = console.model();
            String label = ConsoleHud.label(model);
            if (label == null) return;
            try (GameCanvas canvas = new GameCanvas(game.fontRenderer)) {
                ConsoleHud.draw(canvas, model, width, height, label);
            }
        } catch (RuntimeException | LinkageError failure) {
            hudFailed = true;
            console.reportFailure("CONSOLE_HUD_FAILED", failure);
        }
    }

    public static void openLogDirectory(File root, Optional<String> activeDirectory) {
        openLogDirectory(root, activeDirectory, message -> Logger.getLogger(ConsoleClient.class.getName()).info(message));
    }

    /** The feedback receiver must enqueue immutable text only. It runs on a worker. */
    public static void openLogDirectory(File root, Optional<String> activeDirectory, Consumer<String> feedback) {
        LogDirectory.open(root, activeDirectory, feedback);
    }
}
