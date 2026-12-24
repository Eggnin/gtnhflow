package com.gtnhflow.platform.perception.adapter;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import net.minecraft.world.ChunkPosition;

import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.perception.PerceptionClock;

import com.gtnh.findit.fx.BlockHighlighter;
import com.gtnh.findit.service.blockfinder.ClientBlockFindService;

/**
 * Isolated instance-scoped FindIt adapter (GTNH 2.9.2 FindIt 1.4.8), adapted from proven GTNHRTS
 * {@code FindItBridge} logic without any mutable static state.
 *
 * <p>Results are strictly candidate location hints ({@code TelemetrySource.FINDIT_HINT}) and never
 * prove exact counts, slot layout, or access permissions.
 */
public final class FindItAdapter {

    public static final String ADAPTER_ID = "findit";

    private final PerceptionClock clock;
    private final OptionalBridge<LiveFindItBridge> bridge;

    public FindItAdapter(PerceptionClock clock) {
        this.clock = java.util.Objects.requireNonNull(clock, "clock");
        bridge = new OptionalBridge<>(ADAPTER_ID, "findit", LiveFindItBridge::new);
    }

    public PerceptionAdapterStatus status() {
        return bridge.status();
    }

    public boolean isAvailable() {
        return status().available();
    }

    // Observe only. The player owns FindIt highlights and its search channel.
    public List<BlockPos3> readHighlightedPositions() {
        if (!isAvailable()) {
            return Collections.emptyList();
        }
        return bridge.read(live -> live.snapshotHighlights(clock.epochMillis()), Collections.emptyList());
    }

    private static final class LiveFindItBridge {

        private final Field fBlockHighlighter;
        private final Field fPositions;
        private final Field fExpireHighlight;
        private LiveFindItBridge() {
            try {
                this.fBlockHighlighter = ClientBlockFindService.class.getDeclaredField("blockHighlighter");
                this.fBlockHighlighter.setAccessible(true);
                this.fPositions = BlockHighlighter.class.getDeclaredField("positions");
                this.fPositions.setAccessible(true);
                this.fExpireHighlight = BlockHighlighter.class.getDeclaredField("expireHighlight");
                this.fExpireHighlight.setAccessible(true);
            } catch (NoSuchFieldException ex) {
                throw new IllegalStateException("FindIt highlighter fields changed: " + ex.getMessage(), ex);
            }
        }

        private List<BlockPos3> snapshotHighlights(long nowEpochMs) {
            try {
                ClientBlockFindService svc = ClientBlockFindService.getInstance();
                if (svc == null) {
                    return Collections.emptyList();
                }
                Object hl = fBlockHighlighter.get(svc);
                if (hl == null) {
                    return Collections.emptyList();
                }
                long expire = fExpireHighlight.getLong(hl);
                if (expire <= nowEpochMs) {
                    return Collections.emptyList();
                }
                Object raw = fPositions.get(hl);
                if (!(raw instanceof Collection)) {
                    return Collections.emptyList();
                }
                Object[] snap = ((Collection<?>) raw).toArray();
                if (snap.length == 0) {
                    return Collections.emptyList();
                }
                List<BlockPos3> out = new ArrayList<BlockPos3>(snap.length);
                for (Object elem : snap) {
                    if (elem instanceof ChunkPosition) {
                        ChunkPosition cp = (ChunkPosition) elem;
                        out.add(new BlockPos3(cp.chunkPosX, cp.chunkPosY, cp.chunkPosZ));
                    }
                }
                return Collections.unmodifiableList(out);
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException("Cannot read FindIt highlights", ex);
            }
        }
    }
}
