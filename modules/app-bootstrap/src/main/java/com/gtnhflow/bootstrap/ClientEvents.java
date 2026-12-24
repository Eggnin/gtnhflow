package com.gtnhflow.bootstrap;

import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;

import org.apache.logging.log4j.LogManager;
import org.lwjgl.input.Keyboard;

import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.motor.adapter.Mc1710MotorPlayerController;
import com.gtnhflow.platform.perception.adapter.Mc1710WorldProbeAccess;
import com.gtnhflow.platform.perception.adapter.omniocular.OmniOcular;
import com.gtnhflow.platform.runtime.RuntimeShortcutRegistry;
import com.gtnhflow.platform.ui.UiClient;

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
    private final UiClient display;
    private final ClientSession<WorldClient, EntityClientPlayerMP> session;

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
        Mc1710MotorPlayerController player = new Mc1710MotorPlayerController(
            world.itemKeyAdapter()::fromItemStack,
            StorageWiring.ENABLED || CraftingWiring.ENABLED,
            CraftingWiring.ENABLED);
        ClientPlatform platform = new ClientPlatform(clock, world, player, diagnostics, player.windowPresentation());
        OmniOcular.install(
            platform.diagnosticPerception,
            clock,
            reason -> platform.perception.reportAdapterDegradation("omniocular", "DISPLAY_UNAVAILABLE", reason));
        StorageWiring.install(platform, world, clock);
        CraftingWiring.install(platform, world, player::readPlayerInventorySlots, clock);
        ClientEvents events = new ClientEvents(client, platform);
        FMLCommonHandler.instance()
            .bus()
            .register(events);
        MinecraftForge.EVENT_BUS.register(events);
    }

    private ClientEvents(Minecraft client, ClientPlatform platform) {
        this.client = client;
        this.platform = platform;
        platform.ui.bindDisplay(
            platform.runtime.configService(),
            client.mcDataDir.toPath()
                .resolve("config/gtnhflow/display.properties"));
        display = new UiClient(
            client,
            platform.ui,
            platform.controls(new java.io.File(client.mcDataDir, "logs/gtnhflow")),
            platform.runtime.shortcutRegistry()
                .bindingFor(RuntimeShortcutRegistry.ACTION_TOGGLE_PANEL)
                .orElse("KEY_NONE"));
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
        // The player can change while inbound packets are processed between START and END.
        if (!observeClient()) return;
        // Vanilla may open a menu before the FML key event. Also sample both phases for foreground GUIs.
        boolean escape = Keyboard.isCreated() && Keyboard.isKeyDown(Keyboard.KEY_ESCAPE);
        platform.observeKey(Keyboard.KEY_ESCAPE, escape);
        display.tick(escape);
        boolean focused = client.inGameHasFocus && client.currentScreen == null && !display.selecting();
        if (event.phase == TickEvent.Phase.END) {
            platform.tick(focused && !escape);
        } else if (!focused) {
            platform.motor.yieldForPlayerInput();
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

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onKey(InputEvent.KeyInputEvent event) {
        if (Thread.currentThread() != clientThread || !session.owns(client.theWorld)) return;
        platform.observeKey(Keyboard.getEventKey(), Keyboard.getEventKeyState());
        display.onKey(Keyboard.getEventKey(), Keyboard.getEventKeyState());
    }

    @SubscribeEvent
    public void onOverlay(RenderGameOverlayEvent.Post event) {
        if (event.type == RenderGameOverlayEvent.ElementType.ALL && Thread.currentThread() == clientThread
            && session.owns(client.theWorld)) {
            display.drawHud(event.resolution.getScaledWidth(), event.resolution.getScaledHeight());
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public void onMouse(MouseEvent event) {
        if (Thread.currentThread() != clientThread || !session.owns(client.theWorld)) return;
        // A mouse delta yields camera control without interrupting a task or swallowing the event.
        platform.cameraMotion(event.dx, event.dy);
    }
}
