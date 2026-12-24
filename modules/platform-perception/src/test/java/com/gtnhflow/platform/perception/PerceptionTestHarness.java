package com.gtnhflow.platform.perception;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Deterministic pure-Java test harness for {@code platform-perception} unit tests (P01-P03).
 */
final class PerceptionTestHarness {

    static final DimensionId OVERWORLD = new DimensionId(0);
    static final DimensionId NETHER = new DimensionId(-1);
    static final WorldKey DEFAULT_WORLD = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "test_world", "player");

    private PerceptionTestHarness() {}

    static void allowView(WorldPerceptionService service) {
        service.setSpatialAccessPolicy(new SpatialAccessPolicy(Collections.singletonList(
            SpatialAccessRule.allowRegion("view", OVERWORLD, new BlockPos3(-1000, 0, -1000),
                new BlockPos3(1000, 255, 1000),
                Collections.singleton(com.gtnhflow.api.publicapi.action.AccessCapability.VIEW)))));
    }

    static final class MutableClock implements PerceptionClock {

        long monotonicNanos = 10_000_000_000L;
        long epochMillis = 1_700_000_000_000L;
        long clientTick = 100L;
        long autoAdvancePerMonotonicReadNanos;

        @Override
        public long monotonicNanos() {
            long current = monotonicNanos;
            if (autoAdvancePerMonotonicReadNanos > 0L) {
                monotonicNanos += autoAdvancePerMonotonicReadNanos;
            }
            return current;
        }

        @Override
        public long epochMillis() {
            return epochMillis;
        }

        @Override
        public long clientTick() {
            return clientTick;
        }

        void advanceMs(long millis) {
            monotonicNanos += millis * 1_000_000L;
            epochMillis += millis;
            clientTick += Math.max(1L, millis / 50L);
        }
    }

    static final class FakeWorldProbeAccess implements WorldProbeAccess {

        BlockPos3 playerPos = new BlockPos3(0, 64, 0);
        long heldToken;

        @Override public long heldTerminalToken() { return heldToken; }
        BlockPos3 crosshairPos;
        final Set<String> loadedChunks = new LinkedHashSet<String>();
        final Map<String, PhysicalBlockInfo> blocks = new LinkedHashMap<String, PhysicalBlockInfo>();
        final Map<String, BlockTopologyState> topologyOverrides = new LinkedHashMap<String, BlockTopologyState>();
        final Map<String, Boolean> adapterAvailability = new LinkedHashMap<String, Boolean>();
        final List<BlockPos3> sentWailaRequests = new ArrayList<BlockPos3>();
        boolean sendWailaShouldSucceed = true;
        boolean independentReplyChannel = true;
        boolean failAfterSend;
        private final Thread owner = Thread.currentThread();
        int unloadedBlockAccessAttempts;

        FakeWorldProbeAccess() {
            adapterAvailability.put("waila", Boolean.TRUE);
            adapterAvailability.put("holo_inventory", Boolean.TRUE);
            adapterAvailability.put("findit", Boolean.TRUE);
            adapterAvailability.put("gt5u", Boolean.TRUE);
            adapterAvailability.put("ae2", Boolean.TRUE);
            adapterAvailability.put("storage_drawers", Boolean.TRUE);
            adapterAvailability.put("jabba", Boolean.TRUE);
            loadChunk(OVERWORLD, -1, 0);
            loadChunk(OVERWORLD, 0, -1);
            loadChunk(OVERWORLD, 0, 0);
            loadChunk(OVERWORLD, 1, 0);
            loadChunk(OVERWORLD, 0, 1);
            loadChunk(OVERWORLD, 1, 1);
            loadChunk(NETHER, 0, 0);
        }

        void loadChunk(DimensionId dim, int chunkX, int chunkZ) {
            loadedChunks.add(chunkKey(dim, chunkX, chunkZ));
        }

        void unloadChunk(DimensionId dim, int chunkX, int chunkZ) {
            loadedChunks.remove(chunkKey(dim, chunkX, chunkZ));
        }

        void putBlock(DimensionId dim, PhysicalBlockInfo info) {
            loadChunk(dim, info.position().x() >> 4, info.position().z() >> 4);
            blocks.put(posKey(dim, info.position()), info);
        }

        void removeBlock(DimensionId dim, BlockPos3 pos) {
            blocks.remove(posKey(dim, pos));
        }

        @Override
        public Optional<BlockPos3> playerPosition() {
            return Optional.ofNullable(playerPos);
        }

        @Override
        public Optional<BlockPos3> crosshairBlockPosition() {
            requireOwner();
            return Optional.ofNullable(crosshairPos);
        }

        @Override
        public boolean isChunkLoaded(DimensionId dimensionId, int blockX, int blockZ) {
            requireOwner();
            return loadedChunks.contains(chunkKey(dimensionId, blockX >> 4, blockZ >> 4));
        }

        private void requireOwner() {
            if (Thread.currentThread() != owner) {
                throw new AssertionError("Off-thread world read");
            }
        }

        @Override
        public BlockTopologyState classifyBlock(DimensionId dimensionId, BlockPos3 pos) {
            if (!isChunkLoaded(dimensionId, pos.x(), pos.z())) {
                unloadedBlockAccessAttempts++;
                return BlockTopologyState.UNLOADED;
            }
            BlockTopologyState override = topologyOverrides.get(posKey(dimensionId, pos));
            if (override != null) {
                return override;
            }
            PhysicalBlockInfo info = blocks.get(posKey(dimensionId, pos));
            return info == null ? BlockTopologyState.AIR : info.topologyState();
        }

        @Override
        public Optional<PhysicalBlockInfo> inspectBlock(DimensionId dimensionId, BlockPos3 pos) {
            if (!isChunkLoaded(dimensionId, pos.x(), pos.z())) {
                return Optional.empty();
            }
            return Optional.ofNullable(blocks.get(posKey(dimensionId, pos)));
        }

        @Override
        public boolean hasIndependentWailaReplyChannel() {
            return independentReplyChannel;
        }

        @Override
        public boolean sendActiveWailaRequest(DimensionId dimensionId, BlockPos3 pos) {
            if (!isAdapterAvailable("waila") || !sendWailaShouldSucceed) {
                return false;
            }
            if (!isChunkLoaded(dimensionId, pos.x(), pos.z())) {
                return false;
            }
            sentWailaRequests.add(pos);
            if (failAfterSend) {
                throw new IllegalStateException("Channel failure after dispatch");
            }
            return true;
        }

        @Override
        public boolean isAdapterAvailable(String adapterId) {
            Boolean available = adapterAvailability.get(adapterId);
            return Boolean.TRUE.equals(available);
        }

        @Override
        public Optional<String> adapterUnavailableReason(String adapterId) {
            return isAdapterAvailable(adapterId)
                ? Optional.<String>empty()
                : Optional.of("MOD_NOT_LOADED:" + adapterId);
        }

        private static String chunkKey(DimensionId dim, int cx, int cz) {
            return dim.value() + ":" + cx + "," + cz;
        }

        private static String posKey(DimensionId dim, BlockPos3 pos) {
            return dim.value() + ":" + pos.x() + "," + pos.y() + "," + pos.z();
        }
    }

    static final class RecordingDiagnosticsSink implements DiagnosticsSink {

        final List<DiagnosticsEvent> events = new ArrayList<DiagnosticsEvent>();

        @Override
        public void openWorldSession(SessionId sessionId, DimensionId dimensionId, long epochMillis) {}

        @Override
        public void closeWorldSession(SessionId sessionId, String reason, long epochMillis) {}

        @Override
        public void openTaskArchive(
            TaskId taskId,
            SessionId sessionId,
            String pluginId,
            String title,
            long epochMillis) {}

        @Override
        public void closeTaskArchive(
            TaskId taskId,
            TaskState terminalState,
            String rootCauseCode,
            String summaryText,
            long epochMillis) {}

        @Override
        public void record(DiagnosticsEvent event) {
            events.add(event);
        }

        @Override
        public void submitSnapshot(FieldSnapshotRequest snapshot) {}

        @Override
        public DiagnosticsHealthSnapshot health() {
            return new DiagnosticsHealthSnapshot(
                DiagnosticsHealthState.HEALTHY,
                0,
                1024,
                0L,
                "");
        }

        @Override
        public boolean reserveBudget(ActionId actionId, int estimatedEvents) {
            return true;
        }

        @Override
        public void releaseUnusedReservation(ActionId actionId) {}

        @Override
        public Optional<String> activeLogDirectoryPath() {
            return Optional.empty();
        }

        @Override
        public Optional<String> taskArchiveDirectoryPath(TaskId taskId) {
            return Optional.empty();
        }

        boolean hasReasonCode(String reasonCode) {
            for (DiagnosticsEvent event : events) {
                if (reasonCode.equals(event.reasonCode())) {
                    return true;
                }
            }
            return false;
        }
    }

    static final class InMemoryConfigService implements ConfigService {

        private final Map<String, ConfigSnapshot> store = new LinkedHashMap<String, ConfigSnapshot>();

        @Override
        public ConfigSnapshot read(ConfigScope scope, WorldKey worldKey, String namespace) {
            ConfigSnapshot found = store.get(key(scope, worldKey, namespace));
            if (found != null) {
                return found;
            }
            return new ConfigSnapshot(1, scope, worldKey, namespace, Collections.<String, String>emptyMap());
        }

        @Override
        public void write(ConfigSnapshot snapshot) {
            store.put(key(snapshot.scope(), snapshot.worldKey().orElse(null), snapshot.namespace()), snapshot);
        }

        @Override
        public int currentFormatVersion(String namespace) {
            return 1;
        }

        private static String key(ConfigScope scope, WorldKey worldKey, String namespace) {
            return scope.name() + "|" + worldKey + "|" + namespace;
        }
    }

    static ActionPermit probePermit(
        String token,
        String actionId,
        SessionId sessionId,
        TargetRef targetRef,
        long nowNanos) {
        return new ActionPermit(
            token,
            new ActionId(actionId),
            sessionId,
            new TaskId("task-probe"),
            TaskGeneration.INITIAL,
            ActionKind.ACTIVE_PROBE,
            targetRef,
            null,
            Collections.<String, String>emptyMap(),
            nowNanos,
            nowNanos + 5_000_000_000L);
    }

    static TelemetryPacketPayload wailaPacket(
        BlockPos3 pos,
        String tileTypeId,
        Map<String, String> fields,
        long receivedAtNanos) {
        return new TelemetryPacketPayload(pos.x(), pos.y(), pos.z(), tileTypeId, fields, receivedAtNanos);
    }
}
