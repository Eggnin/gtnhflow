package com.gtnhflow.platform.diagnostics;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.GZIPInputStream;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnhflow.api.publicapi.diagnostics.PlayerFieldState;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;

/**
 * Shared test utilities and deterministic fixtures for platform-diagnostics acceptance tests.
 * Strictly domain-neutral (no business vocabulary).
 */
final class DiagnosticsTestSupport {

    private DiagnosticsTestSupport() {
    }

    static final class MutableClock implements DiagnosticsClock {

        private final AtomicLong epochMillis;
        private final AtomicLong monotonicNanos;

        MutableClock(long initialEpochMillis, long initialMonotonicNanos) {
            this.epochMillis = new AtomicLong(initialEpochMillis);
            this.monotonicNanos = new AtomicLong(initialMonotonicNanos);
        }

        @Override
        public long epochMillis() {
            return epochMillis.get();
        }

        @Override
        public long monotonicNanos() {
            return monotonicNanos.get();
        }

        void advanceMillis(long deltaMs) {
            epochMillis.addAndGet(deltaMs);
            monotonicNanos.addAndGet(deltaMs * 1_000_000L);
        }

        void advanceNanos(long deltaNanos) {
            monotonicNanos.addAndGet(deltaNanos);
        }
    }

    static TargetRef sampleTarget(SessionId sessionId, int x, int y, int z) {
        DimensionId dim = new DimensionId(0);
        return new TargetRef(
            sessionId,
            dim,
            new BlockPos3(x, y, z),
            "side:north",
            1L,
            new ResourceKey("block", dim, x + "," + y + "," + z));
    }

    static SnapshotStamp sampleStamp(SessionId sessionId, long monotonicNanos, long tick) {
        return new SnapshotStamp(
            sessionId,
            new DimensionId(0),
            TelemetrySource.CLIENT_WORLD,
            monotonicNanos,
            tick,
            1L);
    }

    static PlayerFieldState samplePlayerState(int x, int y, int z) {
        List<SlotSnapshot> mainSlots = new ArrayList<SlotSnapshot>();
        mainSlots.add(SlotSnapshot.occupied(0, new ItemKey("minecraft:stone", 0), 32L));
        mainSlots.add(SlotSnapshot.empty(1));
        return new PlayerFieldState(
            new DimensionId(0),
            new BlockPos3(x, y, z),
            x + 0.5,
            (double) y,
            z + 0.5,
            90.0f,
            0.0f,
            0,
            mainSlots,
            Collections.<SlotSnapshot>emptyList(),
            SlotSnapshot.empty(0));
    }

    static SparseTopologySnapshot sampleTopology(SnapshotStamp stamp, int cellCount) {
        Map<BlockPos3, BlockTopologyState> cells = new LinkedHashMap<BlockPos3, BlockTopologyState>();
        for (int i = 0; i < cellCount; i++) {
            cells.put(new BlockPos3(100 + i, 64, 200), BlockTopologyState.SOLID);
        }
        return new SparseTopologySnapshot(
            stamp,
            new BlockPos3(84, 60, 184),
            new BlockPos3(116 + cellCount, 70, 216),
            cells,
            Collections.singleton(new BlockPos3(117 + cellCount, 64, 200)),
            false);
    }

    static String readUtf8(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    static List<JsonObject> readJsonLines(Path jsonlFile) throws IOException {
        List<String> lines = Files.readAllLines(jsonlFile, StandardCharsets.UTF_8);
        List<JsonObject> result = new ArrayList<JsonObject>(lines.size());
        JsonParser parser = new JsonParser();
        for (String line : lines) {
            if (!line.trim().isEmpty()) {
                result.add(parser.parse(line).getAsJsonObject());
            }
        }
        return result;
    }

    static JsonObject readGzipJson(Path gzFile) throws IOException {
        byte[] compressed = Files.readAllBytes(gzFile);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = gzip.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
        }
        String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
        return new JsonParser().parse(text).getAsJsonObject();
    }

    static String readGzipText(Path gzFile) throws IOException {
        byte[] compressed = Files.readAllBytes(gzFile);
        StringBuilder sb = new StringBuilder();
        try (InputStreamReader reader = new InputStreamReader(
            new GZIPInputStream(new ByteArrayInputStream(compressed)),
            StandardCharsets.UTF_8)) {
            char[] buf = new char[1024];
            int n;
            while ((n = reader.read(buf)) >= 0) {
                sb.append(buf, 0, n);
            }
        }
        return sb.toString();
    }
}
