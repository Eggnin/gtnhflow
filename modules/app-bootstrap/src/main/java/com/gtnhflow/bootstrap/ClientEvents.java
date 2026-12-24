package com.gtnhflow.bootstrap;

import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.command.ICommandSender;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;

import org.apache.logging.log4j.LogManager;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.bootstrap.ClientShortcuts.Panel;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.motor.adapter.Mc1710MotorPlayerController;
import com.gtnhflow.platform.perception.adapter.Mc1710WorldProbeAccess;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.InputEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** Installed once from client post-init. Forge's generated event handlers need a public target class. */
@SideOnly(Side.CLIENT)
public final class ClientEvents {

    private final Thread clientThread = Thread.currentThread();
    private final Minecraft client;
    private final ClientPlatform platform;
    private final ClientSession<WorldClient, EntityClientPlayerMP> session;
    private boolean inputThisTick;
    private Panel pending = Panel.NONE;
    private boolean consoleAtStart;
    private boolean commandPending;
    private boolean checkBindings = true;
    private boolean closingClick;
    private boolean closingEscape;

    static void install() {
        Minecraft client = Minecraft.getMinecraft();
        ClientPlatform.Clock clock = new ClientPlatform.Clock();
        DiagnosticsConfig config = DiagnosticsConfig.defaults(
            client.mcDataDir.toPath()
                .resolve("logs/gtnhflow"));
        BlackBoxDiagnosticsSink diagnostics = new BlackBoxDiagnosticsSink(
            config,
            new NioDiagnosticsFileSystem(),
            clock,
            health -> LogManager.getLogger(GtnhFlowMod.MOD_ID)
                .warn("黑匣子状态 {}", health.state()));
        // close() drains the worker queue. The hook retains only the sink, never game objects or the runtime.
        Runtime.getRuntime()
            .addShutdownHook(new Thread(diagnostics::close, "GTNHFlow-Diagnostics-Shutdown"));
        Mc1710WorldProbeAccess world = new Mc1710WorldProbeAccess(clock);
        Mc1710MotorPlayerController player = new Mc1710MotorPlayerController(world.itemKeyAdapter()::fromItemStack);
        ClientPlatform platform = new ClientPlatform(clock, world, player, diagnostics, client.mcDataDir);
        ClientEvents events = new ClientEvents(client, platform);
        platform.shortcuts.register(client.gameSettings);
        ClientConsoleCommand command = new ClientConsoleCommand(events::requestConsole);
        if (!ClientCommandHandler.instance.getCommands()
            .containsKey(command.getCommandName())) {
            ClientCommandHandler.instance.registerCommand(command);
        } else {
            platform.console.reportFailure("CONSOLE_COMMAND_CONFLICT", new IllegalStateException("/gtnhflow 已被占用"));
        }
        FMLCommonHandler.instance()
            .bus()
            .register(events);
        MinecraftForge.EVENT_BUS.register(events);
    }

    private ClientEvents(Minecraft client, ClientPlatform platform) {
        this.client = client;
        this.platform = platform;
        ClientWorldUpdates updates = new ClientWorldUpdates(platform.perception);
        session = new ClientSession<>(
            platform,
            world -> world.addWorldAccess(updates),
            world -> world.removeWorldAccess(updates));
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (Thread.currentThread() != clientThread) {
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            if (checkBindings) {
                platform.shortcuts.checkConflicts(client.gameSettings);
            }
            checkBindings = client.currentScreen != null;
        }
        // The player can change while inbound packets are processed between START and END.
        if (!observeClient()) {
            inputThisTick = false;
            commandPending = false;
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            pending = commandPending && canOpen() ? Panel.OVERVIEW : Panel.NONE;
            commandPending = false;
            consoleAtStart = platform.console.isOpen();
        }
        int stopKey = platform.shortcuts.emergencyKey();
        if (Keyboard.isCreated() && (Keyboard.isKeyDown(stopKey) || Keyboard.isKeyDown(Keyboard.KEY_END))) {
            pending = Panel.NONE;
            platform.emergencyStop();
        }
        if (manualInputHeld(stopKey)) {
            takeOver();
        }
        if (event.phase == TickEvent.Phase.END) {
            // FML fires inside Keyboard.next(), before vanilla consumes inventory/chat and other bindings.
            // Wait for that loop to finish, then give any newly opened screen priority.
            if (pending != Panel.NONE && canOpen()) {
                platform.consoleClient.open(pending == Panel.RESTRICTIONS);
            }
            pending = Panel.NONE;
            // Keep even a short press or wheel motion latched through this dispatch.
            platform.manualInput(inputThisTick);
            inputThisTick = false;
            platform.tick(!consoleAtStart && !platform.console.isOpen() && !closingClick && !closingEscape);
        }
    }

    private boolean observeClient() {
        WorldClient world = client.theWorld;
        EntityClientPlayerMP player = client.thePlayer;
        // Network disconnect notifications may arrive on Netty. Use only main-thread world/channel state.
        if (world == null || world.provider == null
            || player == null
            || player.worldObj != world
            || player.sendQueue == null
            || !player.sendQueue.getNetworkManager()
                .isChannelOpen()) {
            session.disconnect();
            return false;
        }
        if (!session.matches(world, player, world.provider.dimensionId)) {
            pending = Panel.NONE;
            commandPending = false;
            closingClick = false;
            closingEscape = false;
            inputThisTick = false;
            session.observe(world, player, world.provider.dimensionId, this::profile);
        }
        return true;
    }

    private WorldKey profile() {
        boolean local = client.isSingleplayer();
        ServerData server = client.func_147104_D();
        String id = local ? client.getIntegratedServer()
            .getFolderName() : server == null ? null : server.serverIP;
        // Direct connections without a profile must never share another server's authorizations.
        if (id == null || id.trim()
            .isEmpty()) {
            id = "temporary-" + UUID.randomUUID();
        }
        return new WorldKey(
            local ? WorldKey.Mode.SINGLEPLAYER : WorldKey.Mode.MULTIPLAYER,
            id,
            client.thePlayer.getUniqueID()
                .toString());
    }

    @SubscribeEvent
    public void onEntityJoin(EntityJoinWorldEvent event) {
        if (Thread.currentThread() == clientThread && event.world == client.theWorld
            && event.entity == client.thePlayer) {
            observeClient();
        }
    }

    @SubscribeEvent
    public void onUnload(WorldEvent.Unload event) {
        if (Thread.currentThread() == clientThread) {
            session.unload(event.world);
        }
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        if (Thread.currentThread() == clientThread && session.owns(event.world)) {
            platform.perception.notifyChunkUnloaded(
                platform.perception.currentDimensionId(),
                event.getChunk().xPosition,
                event.getChunk().zPosition);
        }
    }

    private void requestConsole(ICommandSender sender) {
        // GuiChat submits before displayGuiScreen(null). Do not replace it or a successor screen.
        if (Thread.currentThread() == clientThread && currentSession()
            && sender == client.thePlayer
            && client.currentScreen instanceof GuiChat) {
            commandPending = true;
        }
    }

    private boolean currentSession() {
        WorldClient world = client.theWorld;
        return world != null && world.provider != null
            && client.thePlayer != null
            && session.matches(world, client.thePlayer, world.provider.dimensionId);
    }

    private boolean canOpen() {
        return currentSession() && client.inGameHasFocus
            && client.currentScreen == null
            && client.thePlayer.isEntityAlive()
            && client.thePlayer.openContainer == client.thePlayer.inventoryContainer;
    }

    @SubscribeEvent
    public void onHud(RenderGameOverlayEvent.Post event) {
        if (Thread.currentThread() == clientThread && event.type == RenderGameOverlayEvent.ElementType.ALL
            && currentSession()) {
            platform.consoleClient.drawHud(event.resolution.getScaledWidth(), event.resolution.getScaledHeight());
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onKey(InputEvent.KeyInputEvent event) {
        if (Thread.currentThread() != clientThread || !session.owns(client.theWorld) || !Keyboard.getEventKeyState()) {
            return;
        }
        int key = Keyboard.getEventKey();
        if (key == Keyboard.KEY_END || key == platform.shortcuts.emergencyKey()) {
            pending = Panel.NONE;
            platform.emergencyStop();
            return;
        }
        if (platform.console.isOpen()) {
            return;
        }
        Panel panel = platform.shortcuts.panel(key, client.gameSettings);
        if (panel != Panel.NONE && canOpen()) {
            if (platform.hasInFlightControl()) {
                takeOver();
            }
            if (!Keyboard.isRepeatEvent()) {
                pending = panel;
            }
        } else {
            takeOver();
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public void onMouse(MouseEvent event) {
        if (Thread.currentThread() != clientThread || !session.owns(client.theWorld) || platform.console.isOpen()) {
            return;
        }
        if (!event.isCanceled() && event.buttonstate && event.button >= 0 && canOpen()) {
            Panel panel = platform.shortcuts.panel(event.button - 100, client.gameSettings);
            if (panel != Panel.NONE) {
                if (platform.hasInFlightControl()) {
                    takeOver();
                }
                pending = panel;
                return;
            }
        }
        if (event.buttonstate || event.dwheel != 0 || event.dx != 0 || event.dy != 0) {
            takeOver();
        }
    }

    private void takeOver() {
        inputThisTick = true;
        platform.manualInput(true);
    }

    private boolean manualInputHeld(int stopKey) {
        if (platform.console.isOpen()) {
            return platform.hasInFlightControl();
        }
        // A GUI close can span several ticks. Wait for release without treating that click as an attack.
        closingClick = (consoleAtStart || closingClick) && Mouse.isCreated() && Mouse.isButtonDown(0);
        closingEscape = (consoleAtStart || closingEscape) && Keyboard.isCreated()
            && Keyboard.isKeyDown(Keyboard.KEY_ESCAPE);
        if (!client.inGameHasFocus || client.currentScreen != null) {
            return true;
        }
        if (consoleAtStart) {
            return platform.hasInFlightControl();
        }
        if (Mouse.isCreated()) {
            for (int button = 0; button < Mouse.getButtonCount(); button++) {
                if (!(closingClick && button == 0) && Mouse.isButtonDown(button)
                    && (platform.shortcuts.panel(button - 100, client.gameSettings) == Panel.NONE
                        || platform.hasInFlightControl())) {
                    return true;
                }
            }
        }
        if (Keyboard.isCreated()) {
            for (int key = 1; key < Keyboard.KEYBOARD_SIZE; key++) {
                if (key != stopKey && key != Keyboard.KEY_END
                    && !(closingEscape && key == Keyboard.KEY_ESCAPE)
                    && Keyboard.isKeyDown(key)
                    && (platform.shortcuts.panel(key, client.gameSettings) == Panel.NONE
                        || platform.hasInFlightControl())) {
                    return true;
                }
            }
        }
        return false;
    }
}
