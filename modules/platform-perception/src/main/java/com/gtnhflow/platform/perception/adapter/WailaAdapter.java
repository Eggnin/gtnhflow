package com.gtnhflow.platform.perception.adapter;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Map;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import com.gtnhflow.api.publicapi.model.BlockPos3;

import cpw.mods.fml.relauncher.ReflectionHelper;
import mcp.mobius.waila.Waila;
import mcp.mobius.waila.network.Message0x01TERequest;
import mcp.mobius.waila.network.WailaPacketHandler;

/**
 * Isolated WAILA adapter (GTNH 2.9.2 Waila 1.19.x). All {@code mcp.mobius.waila.*} references are
 * strictly confined to the guarded inner bridge so missing WAILA degrades cleanly without crashing
 * startup (ARCHITECTURE_RULES.md §8.2).
 */
public final class WailaAdapter {

    public static final String ADAPTER_ID = "waila";

    private final OptionalBridge<LiveWailaBridge> bridge;

    public WailaAdapter() {
        bridge = new OptionalBridge<>(ADAPTER_ID, "Waila", LiveWailaBridge::new);
    }

    public PerceptionAdapterStatus status() {
        return bridge.status();
    }

    public boolean isAvailable() {
        return status().available();
    }

    /**
     * Dispatches a single WAILA {@code Message0x01TERequest} for {@code pos}. Caller (the single-flight
     * controller) enforces rate, distance, and concurrency limits.
     */
    boolean sendTileEntityRequest(World world, BlockPos3 pos) {
        if (world == null || pos == null || !bridge.read(LiveWailaBridge::serverPresent, false)) {
            return false;
        }
        if (!Mc1710WorldProbeAccess.loaded(world, pos.x(), pos.z())) {
            return false;
        }
        TileEntity te = world.getTileEntity(pos.x(), pos.y(), pos.z());
        if (te == null || te.isInvalid()) {
            return false;
        }
        // After entering the transport, an exception cannot prove NOT_SENT.
        return bridge.send(live -> live.sendRequest(te));
    }

    /**
     * Extracts the canonical TileEntity registration name matching WAILA's {@code WailaID} field
     * (mirrors {@code Message0x01TERequest}'s {@code TileEntity.classToNameMap} lookup).
     */
    public String extractTileEntityRegistrationId(TileEntity te) {
        return te == null ? "" : bridge.read(live -> live.registrationId(te), "");
    }

    private static final class LiveWailaBridge {

        private final Map<?, ?> tileNames;

        private LiveWailaBridge() {
            Field field = ReflectionHelper.findField(TileEntity.class, "classToNameMap", "field_145853_j");
            try {
                tileNames = (Map<?, ?>) field.get(null);
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException("Tile registration table unavailable", ex);
            }
            if (WailaPacketHandler.INSTANCE == null) {
                throw new IllegalStateException("WailaPacketHandler.INSTANCE is null");
            }
        }

        private String registrationId(TileEntity te) {
            Object name = tileNames.get(te.getClass());
            return name instanceof String ? (String) name : "";
        }

        private boolean serverPresent() {
            return Waila.instance != null && Waila.instance.serverPresent;
        }

        private boolean sendRequest(TileEntity te) {
            Message0x01TERequest request = new Message0x01TERequest(te, new HashSet<String>());
            WailaPacketHandler.INSTANCE.sendToServer(request);
            return true;
        }
    }
}
