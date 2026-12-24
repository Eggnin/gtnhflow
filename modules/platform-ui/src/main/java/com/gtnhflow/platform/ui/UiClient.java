package com.gtnhflow.platform.ui;

import java.util.List;
import java.util.Objects;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.ChatComponentText;
import net.minecraftforge.client.ClientCommandHandler;

import org.lwjgl.input.Keyboard;

import cpw.mods.fml.client.registry.ClientRegistry;

import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;

/** Connects vanilla input to an ordinary screen. The world picker only observes an explicit selection. */
public final class UiClient {
    private final Thread client = Thread.currentThread();
    private final Minecraft game;
    private final UiHost host;
    private final PlayerCommands player;
    private final KeyBinding toggle;
    private SessionId session;
    private PlayerTool picking;
    private boolean pending, review, hudFailed;

    public UiClient(Minecraft game, UiHost host, PlayerCommands player, String preferredKey) {
        this.game = game;
        this.host = host;
        this.player = player;
        int code = Keyboard.getKeyIndex(preferredKey.startsWith("KEY_") ? preferredKey.substring(4) : preferredKey);
        if (code == Keyboard.KEY_ESCAPE || occupied(code)) code = Keyboard.KEY_NONE;
        toggle = new KeyBinding("key.gtnhflow.panel", code, "GTNH Flow");
        ClientRegistry.registerKeyBinding(toggle);
        ClientCommandHandler.instance.registerCommand(new OpenCommand());
    }

    private boolean occupied(int key) {
        for (KeyBinding entry : game.gameSettings.keyBindings) {
            if (entry != toggle && entry.getKeyCode() == key) return true;
        }
        return false;
    }

    private boolean active() {
        return Thread.currentThread() == client && host.model().session != null && game.thePlayer != null
            && game.theWorld != null && game.thePlayer.worldObj == game.theWorld;
    }

    public boolean selecting() { return picking != null; }

    public void onKey(int key, boolean down) {
        if (!active() || !down || Keyboard.isRepeatEvent()) return;
        if (key == Keyboard.KEY_ESCAPE) {
            picking = null;
            pending = false;
            return;
        }
        if (game.currentScreen != null || !game.inGameHasFocus) return;
        if (picking != null && (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER)) {
            PlayerTool tool = picking;
            picking = null;
            if (!host.model().session.equals(session) || !host.tools().contains(tool) || host.stopped()) return;
            try {
                TargetRef target = tool.target().orElse(null);
                host.event("world_select", "已结束准星选择", target == null);
                open(false, tool, target);
            } catch (RuntimeException | LinkageError error) {
                host.reportFailure("WORLD_SELECTION_FAILED", error);
            }
        } else if (key != Keyboard.KEY_NONE && key == toggle.getKeyCode() && !occupied(key)) {
            picking = null;
            open(false, null, null);
        }
    }

    public void tick(boolean escape) {
        host.pollDisplay();
        if (!Objects.equals(session, host.model().session)) {
            session = host.model().session;
            picking = null;
            pending = false;
            hudFailed = false;
        }
        if (escape || host.stopped() || game.currentScreen != null || picking != null && !host.tools().contains(picking)) {
            picking = null;
        }
        if (pending) {
            pending = false;
            if (!escape && active() && game.currentScreen == null) open(review, null, null);
        }
    }

    private void open(boolean check, PlayerTool tool, TargetRef picked) {
        if (!active() || game.currentScreen != null) return;
        Desk desk = new Desk(host, player);
        try {
            desk.open(check, tool, picked);
            if (!desk.valid()) return;
            FlowScreen screen = new FlowScreen(desk, toggle::getKeyCode, choice -> {
                if (desk.session.equals(host.model().session) && !host.stopped() && host.tools().contains(choice)) {
                    picking = choice;
                    session = desk.session;
                    host.event("world_select_start", "进入准星选择", false);
                }
            });
            game.displayGuiScreen(screen);
            if (game.currentScreen != screen) desk.close();
        } catch (RuntimeException | LinkageError error) {
            desk.close();
            host.reportFailure("DESK_OPEN_FAILED", error);
        }
    }

    public void drawHud(int width, int height) {
        if (hudFailed || !active() || game.currentScreen != null || game.gameSettings.hideGUI
            || game.gameSettings.showDebugInfo) return;
        try {
            String label = null;
            boolean stop = host.stopped();
            if (stop) label = "系统急停 · 请检查现场";
            else if (picking != null && host.model().session.equals(session)) {
                label = picking.label + "  /  对准方块按 Enter 选取  ·  Esc 退出并暂停";
            } else if (host.model().hud) {
                List<TaskSnapshot> active = player.tasks.get();
                if (!active.isEmpty()) {
                    TaskSnapshot first = active.get(0);
                    String progress = host.progress(first).map(p -> p.text).orElse("");
                    label = DeskPages.state(first.state()) + "  " + (progress.isEmpty() ? first.summary() : progress)
                        + (active.size() > 1 ? "  +" + (active.size() - 1) : "");
                } else if (!player.restrictions.get().isEmpty()) label = "有待核对资源";
            }
            if (label == null) return;
            try (GameCanvas canvas = new GameCanvas(game.fontRenderer)) {
                PanelWidgets ui = new PanelWidgets(canvas, host.kit().themeTokens(), new java.util.ArrayList<>(), -1, -1);
                int w = Math.min(width - 12, canvas.width(PanelWidgets.plain(label)) + 18);
                PanelRect band = new PanelRect(picking == null ? 6 : (width - w) / 2,
                    picking == null ? 6 : height / 2 + 18, w, canvas.lineHeight() + 9);
                ui.fill(band, "shell");
                ui.border(band, "edge");
                ui.fill(band.left(2), stop ? "bad" : "accent");
                ui.label(band.pad(7, 0), label, "ink");
            }
        } catch (RuntimeException | LinkageError error) {
            hudFailed = true;
            picking = null;
            host.reportFailure("DESK_HUD_FAILED", error);
        }
    }

    private final class OpenCommand extends CommandBase {
        @Override public String getCommandName() { return "gtnhflow"; }
        @Override public String getCommandUsage(ICommandSender sender) { return "/gtnhflow [check]"; }
        @Override public boolean canCommandSenderUseCommand(ICommandSender sender) {
            return active() && sender == game.thePlayer;
        }
        @Override public void processCommand(ICommandSender sender, String[] args) {
            if (!canCommandSenderUseCommand(sender)) return;
            if (args.length > 1 || args.length == 1 && !"check".equals(args[0])) {
                sender.addChatMessage(new ChatComponentText(getCommandUsage(sender)));
                return;
            }
            // GuiChat closes itself after the command returns. Open only on the next in-world tick.
            session = host.model().session;
            picking = null;
            pending = true;
            review = args.length == 1;
        }
    }
}
