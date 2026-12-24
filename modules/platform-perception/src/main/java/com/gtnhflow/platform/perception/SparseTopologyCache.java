package com.gtnhflow.platform.perception;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;

/**
 * Loaded-chunk-only sparse block topology cache shared by navigation and diagnostics captures
 * (specs/platform-perception.md §3.2).
 *
 * <ul>
 *   <li>Unloaded chunks are explicitly represented as {@link BlockTopologyState#UNLOADED} and are
 *       NEVER treated as air or force-loaded.</li>
 *   <li>Respects the main-thread soft budget (default 5 ms), degrading cleanly to
 *       {@code degradedPartial = true} when exceeded.</li>
 *   <li>Cache reads return immutable snapshots without mutating {@code capturedAtMonotonicNanos}.</li>
 * </ul>
 */
public final class SparseTopologyCache {

    private final PerceptionConfig config;
    private final PerceptionClock clock;
    private final WorldProbeAccess worldAccess;
    private final Map<TopologyCacheKey, Capture> cache = new LinkedHashMap<>(16, 0.75f, true);
    private static final int MAX_CACHED_REGIONS = 8;
    private long snapshotSequence;

    private long topologyVersion = 1L;

    public SparseTopologyCache(
        PerceptionConfig config,
        PerceptionClock clock,
        WorldProbeAccess worldAccess) {
        this.config = Objects.requireNonNull(config, "config");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.worldAccess = Objects.requireNonNull(worldAccess, "worldAccess");
    }

    public Optional<SparseTopologySnapshot> latestTopology(
        SessionId sessionId,
        DimensionId dimensionId,
        BlockPos3 center,
        int requestedRadius) {
        if (sessionId == null || dimensionId == null || center == null) {
            return Optional.empty();
        }
        int clampedRadius = Math.max(0, Math.min(requestedRadius, config.maxTopologyRadius()));
        TopologyCacheKey key = new TopologyCacheKey(dimensionId, center, clampedRadius, topologyVersion);
        Capture capture = cache.get(key);
        if (capture == null || !capture.session.equals(sessionId)) {
            if (cache.size() >= MAX_CACHED_REGIONS) {
                cache.remove(cache.keySet().iterator().next());
            }
            capture = new Capture(key, sessionId);
            cache.put(key, capture);
        }
        return Optional.of(capture.resume());
    }

    /** Only publish complete bounds. Missing cells inside a published box mean AIR in the API. */
    private final class Capture {

        private final TopologyCacheKey key;
        private final SessionId session;
        private final long started = clock.monotonicNanos();
        private final long firstTick = clock.clientTick();
        private final Map<BlockPos3, BlockTopologyState> nonAir = new LinkedHashMap<>();
        private final Set<BlockPos3> unloaded = new LinkedHashSet<>();
        private long lastTick;
        private long cursor;
        private SparseTopologySnapshot published;

        Capture(TopologyCacheKey key, SessionId session) {
            this.key = key;
            this.session = session;
        }

        SparseTopologySnapshot resume() {
            if (published != null && (!published.degradedPartial() || lastTick == clock.clientTick())) {
                return published;
            }
            lastTick = clock.clientTick();
            long start = clock.monotonicNanos();
            int r = key.radius;
            long width = 2L * r + 1;
            long volume = width * width * width;
            if (published == null) {
                sample(key.center);
            }
            long firstCursor = cursor;
            while (cursor < volume) {
                if (cursor > firstCursor && clock.monotonicNanos() - start >= config.topologySoftBudgetNanos()) {
                    // Keep the in-progress scan private. Consumers may safely query the center
                    // until a subsequent tick completes the requested volume.
                    if (published == null) {
                        published = snapshot(0, true);
                    }
                    return published;
                }
                int x = (int) (cursor / width / width) - r;
                int y = (int) (cursor % width) - r;
                int z = (int) ((cursor / width) % width) - r;
                if (x != 0 || y != 0 || z != 0) {
                    sample(key.center.offset(x, y, z));
                }
                cursor++;
            }
            published = snapshot(r, false);
            nonAir.clear();
            unloaded.clear();
            return published;
        }

        private void sample(BlockPos3 pos) {
            BlockTopologyState state = worldAccess.isChunkLoaded(key.dimensionId, pos.x(), pos.z())
                ? worldAccess.classifyBlock(key.dimensionId, pos) : BlockTopologyState.UNLOADED;
            if (state == null || state == BlockTopologyState.UNLOADED) {
                unloaded.add(pos);
            } else if (state != BlockTopologyState.AIR) {
                nonAir.put(pos, state);
            }
        }

        private SparseTopologySnapshot snapshot(int r, boolean partial) {
            SnapshotStamp stamp = new SnapshotStamp(session, key.dimensionId, TelemetrySource.CLIENT_WORLD,
                started, firstTick, ++snapshotSequence);
            if (partial) {
                Map<BlockPos3, BlockTopologyState> cell = nonAir.containsKey(key.center)
                    ? java.util.Collections.singletonMap(key.center, nonAir.get(key.center))
                    : java.util.Collections.emptyMap();
                Set<BlockPos3> boundary = unloaded.contains(key.center)
                    ? java.util.Collections.singleton(key.center) : java.util.Collections.emptySet();
                return new SparseTopologySnapshot(stamp, key.center, key.center, cell, boundary, true);
            }
            return new SparseTopologySnapshot(stamp, key.center.offset(-r, -r, -r),
                key.center.offset(r, r, r), nonAir, unloaded, false);
        }
    }

    public void invalidateOnWorldMutation() {
        topologyVersion++;
        cache.clear();
    }

    public void invalidateForSessionChange() {
        topologyVersion++;
        cache.clear();
    }

    public long currentVersion() {
        return topologyVersion;
    }

    private static final class TopologyCacheKey {

        private final DimensionId dimensionId;
        private final BlockPos3 center;
        private final int radius;
        private final long version;

        private TopologyCacheKey(DimensionId dimensionId, BlockPos3 center, int radius, long version) {
            this.dimensionId = dimensionId;
            this.center = center;
            this.radius = radius;
            this.version = version;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof TopologyCacheKey)) {
                return false;
            }
            TopologyCacheKey other = (TopologyCacheKey) o;
            return radius == other.radius
                && version == other.version
                && dimensionId.equals(other.dimensionId)
                && center.equals(other.center);
        }

        @Override
        public int hashCode() {
            return Objects.hash(dimensionId, center, radius, version);
        }
    }
}
