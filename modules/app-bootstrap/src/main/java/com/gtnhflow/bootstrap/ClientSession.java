package com.gtnhflow.bootstrap;

import java.util.function.Consumer;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.WorldKey;

/** Client-thread ownership of a single world's event subscription. Compare identities, never display names. */
final class ClientSession<W, P> {

    private final ClientPlatform platform;
    private final Consumer<W> subscribe;
    private final Consumer<W> unsubscribe;
    private W world;
    private P player;
    private int dimension;

    ClientSession(ClientPlatform platform, Consumer<W> subscribe, Consumer<W> unsubscribe) {
        this.platform = platform;
        this.subscribe = subscribe;
        this.unsubscribe = unsubscribe;
    }

    boolean owns(Object source) {
        return world != null && source == world;
    }

    void observe(W currentWorld, P currentPlayer, int currentDimension, Supplier<WorldKey> profile) {
        if (world == currentWorld && player == currentPlayer && dimension == currentDimension) {
            return;
        }
        String reason = world != currentWorld ? "WORLD_JOINED"
            : dimension != currentDimension ? "DIMENSION_CHANGED" : "PLAYER_ENTITY_REPLACED";
        if (world != null) {
            unsubscribe.accept(world);
        }
        platform.join(profile.get(), new DimensionId(currentDimension), reason);
        world = currentWorld;
        player = currentPlayer;
        dimension = currentDimension;
        subscribe.accept(world);
    }

    void unload(Object source) {
        if (owns(source)) {
            disconnect();
        }
    }

    void disconnect() {
        if (world != null) {
            platform.leave("WORLD_UNLOADED");
            unsubscribe.accept(world);
            world = null;
            player = null;
        }
    }
}
