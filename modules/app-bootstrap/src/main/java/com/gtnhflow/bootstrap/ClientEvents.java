package com.gtnhflow.bootstrap;

import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;

import org.apache.logging.log4j.LogManager;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.motor.adapter.Mc1710MotorPlayerController;
import com.gtnhflow.platform.perception.adapter.Mc1710WorldProbeAccess;
import com.gtnhflow.platform.runtime.RuntimeShortcutRegistry;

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
        ClientPlatform platform = new ClientPlatform(clock, world, player, diagnostics);
        ClientEvents events = new ClientEvents(client, platform);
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
        // The player can change while inbound packets are processed between START and END.
        if (!observeClient()) {
            inputThisTick = false;
            return;
        }
        int stopKey = emergencyKey();
        if (Keyboard.isCreated() && Keyboard.isKeyDown(stopKey)) {
            platform.emergencyStop();
        }
        if (manualInputHeld(stopKey)) {
            takeOver();
        }
        if (event.phase == TickEvent.Phase.END) {
            // Keep even a short press or wheel motion latched through this dispatch.
            platform.manualInput(inputThisTick);
            inputThisTick = false;
            platform.tick();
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
        session.observe(world, player, world.provider.dimensionId, this::profile);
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
        if (Thread.currentThread() == clientThread && session.owns(client.theWorld) && Keyboard.getEventKeyState()) {
            int key = Keyboard.getEventKey();
            if (key != Keyboard.KEY_NONE && key == emergencyKey()) {
                platform.emergencyStop();
            } else {
                takeOver();
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public void onMouse(MouseEvent event) {
        if (Thread.currentThread() == clientThread && session.owns(client.theWorld)
            && (event.buttonstate || event.dwheel != 0 || event.dx != 0 || event.dy != 0)) {
            takeOver();
        }
    }

    private void takeOver() {
        inputThisTick = true;
        platform.manualInput(true);
    }

    private int emergencyKey() {
        String name = platform.runtime.shortcutRegistry()
            .bindingFor(RuntimeShortcutRegistry.ACTION_EMERGENCY_STOP)
            .orElse("KEY_END");
        int key = Keyboard.getKeyIndex(name.startsWith("KEY_") ? name.substring(4) : name);
        return key == Keyboard.KEY_NONE ? Keyboard.KEY_END : key;
    }

    private boolean manualInputHeld(int stopKey) {
        // GUI screens may consume key/mouse events. Poll physical state without changing any vanilla binding.
        if (!client.inGameHasFocus || client.currentScreen != null) {
            return true;
        }
        if (Mouse.isCreated()) {
            for (int button = 0; button < Mouse.getButtonCount(); button++) {
                if (Mouse.isButtonDown(button)) {
                    return true;
                }
            }
        }
        if (Keyboard.isCreated()) {
            for (int key = 1; key < Keyboard.KEYBOARD_SIZE; key++) {
                if (key != stopKey && Keyboard.isKeyDown(key)) {
                    return true;
                }
            }
        }
        return false;
    }
}
