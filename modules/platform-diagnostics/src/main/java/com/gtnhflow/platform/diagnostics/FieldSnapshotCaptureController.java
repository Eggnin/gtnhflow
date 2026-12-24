package com.gtnhflow.platform.diagnostics;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.diagnostics.OpenWindowFieldState;
import com.gtnhflow.api.publicapi.diagnostics.PlayerFieldState;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;

/**
 * Main-thread soft-budget (5 ms) capture coordinator and player-triggered multi-frame
 * full-loaded-chunk snapshot exporter (specs/platform-diagnostics.md §3.2, D02).
 *
 * <p>Operates strictly on pure immutable snapshots supplied by callbacks (zero Minecraft classes,
 * zero synchronous disk IO on the client main thread).
 */
public final class FieldSnapshotCaptureController {

    private static final int MAX_PARTIAL_ATTEMPTS = 100;
    private static final long MAX_SUPPLEMENT_AGE_NANOS = 5_000_000_000L;

    /** Only source events trigger capture. A health notice must never trigger a recursive capture. */
    public static boolean triggersCapture(DiagnosticsEvent event) {
        Objects.requireNonNull(event, "event");
        if ("platform-diagnostics".equals(event.moduleName())) return false;
        if (event.category() == DiagCategory.GATE_REJECT || event.category() == DiagCategory.UNCAUGHT_ERROR) return true;
        if (!"platform-runtime".equals(event.moduleName())) return false;
        String reason = event.reasonCode();
        if (event.category() == DiagCategory.ACTION_TRACE) return "ATOMIC_UNKNOWN".equals(reason);
        return event.category() == DiagCategory.TASK_LIFECYCLE && ("TASK_SUBMITTED".equals(reason)
            || "TASK_SUCCEEDED".equals(reason) || "TASK_FAILED".equals(reason) || "TASK_CANCELLED".equals(reason));
    }

    private final BlackBoxDiagnosticsSink sink;
    private final DiagnosticsClock clock;
    private final long softBudgetNanos;
    private final int captureRadiusBlocks;

    private final List<PendingSupplementJob> pendingSupplements = new ArrayList<PendingSupplementJob>();
    private ActiveChunkExportJob activeChunkExport;

    public FieldSnapshotCaptureController(BlackBoxDiagnosticsSink sink, DiagnosticsClock clock) {
        this.sink = Objects.requireNonNull(sink, "sink");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.softBudgetNanos = sink.config().softCaptureBudgetNanos();
        this.captureRadiusBlocks = sink.config().captureRadiusBlocks();
    }

    public int captureRadiusBlocks() {
        return captureRadiusBlocks;
    }

    public long softBudgetNanos() {
        return softBudgetNanos;
    }

    /**
     * Executes a single diagnostic field capture under the 5 ms soft budget:
     * <ol>
     *   <li>If the trigger is a duplicate {@code GATE_REJECT} on the same target within 5 s,
     *       skips peripheral topology scanning completely and reuses the previous topology ID.</li>
     *   <li>Captures core evidence (player, open window, target telemetry, known inventories) immediately.</li>
     *   <li>If elapsed time already exceeds the 5 ms soft budget or scanning peripheral slices exceeds it,
     *       immediately submits the core snapshot with {@code degradedSampling = true} and defers
     *       remaining peripheral topology slices across subsequent ticks via {@link #tickPendingWork()}.</li>
     * </ol>
     */
    public CaptureResult captureField(
        String snapshotId,
        SnapshotStamp stamp,
        String triggerReason,
        TaskId taskId,
        TargetRef targetRef,
        Supplier<CoreFieldEvidence> coreSupplier,
        int peripheralSliceCount,
        IntFunction<SparseTopologySnapshot> peripheralSliceSupplier) {
        Objects.requireNonNull(snapshotId, "snapshotId");
        Objects.requireNonNull(stamp, "stamp");
        Objects.requireNonNull(triggerReason, "triggerReason");
        Objects.requireNonNull(coreSupplier, "coreSupplier");

        long startNanos = clock.monotonicNanos();

        Optional<String> reusableTopologyId = sink.reusableTopologySnapshotId(
            targetRef,
            triggerReason,
            stamp.capturedAtMonotonicNanos());

        CoreFieldEvidence core = Objects.requireNonNull(coreSupplier.get(), "coreSupplier returned null");

        if (reusableTopologyId.isPresent()) {
            long duration = Math.max(0L, clock.monotonicNanos() - startNanos);
            boolean degraded = duration > softBudgetNanos;
            FieldSnapshotRequest req = buildRequest(
                snapshotId,
                stamp,
                triggerReason,
                taskId,
                targetRef,
                core,
                null,
                reusableTopologyId.get(),
                duration,
                degraded,
                null,
                null,
                Collections.singletonMap("captureRadiusBlocks", Integer.toString(captureRadiusBlocks)));
            sink.submitSnapshot(req);
            return new CaptureResult(snapshotId, true, degraded, 0, duration);
        }

        // A partial capture is not reusable evidence. Link each rejection's own core to the one
        // pending supplement, including its failure/cancellation record if it never completes.
        if (peripheralSliceCount == 1 && targetRef != null && triggerReason.startsWith("GATE_REJECT")) {
            long window = Math.min(MAX_SUPPLEMENT_AGE_NANOS, sink.config().targetRejectThrottleMs() * 1_000_000L);
            for (PendingSupplementJob pending : pendingSupplements) {
                long age = startNanos - pending.supplementStartNanos;
                if (age < 0 || age >= window || pending.totalSlices != 1 || !targetRef.equals(pending.targetRef)
                    || !pending.triggerReason.startsWith("GATE_REJECT")) continue;
                Map<String, String> linked = new LinkedHashMap<>();
                linked.put("captureRadiusBlocks", Integer.toString(captureRadiusBlocks));
                linked.put("topologyState", "PENDING");
                linked.put("pendingPrimarySnapshotId", pending.primarySnapshotId);
                linked.put("pendingTopologySnapshotId", pending.primarySnapshotId + "-supplement-0");
                long duration = Math.max(0L, clock.monotonicNanos() - startNanos);
                sink.submitSnapshot(buildRequest(snapshotId, stamp, triggerReason, taskId, targetRef, core, null,
                    null, duration, true, null, null, linked));
                return new CaptureResult(snapshotId, false, true, 0, duration);
            }
        }

        SparseTopologySnapshot inlineTopology = null;
        int deferredRemaining = 0;
        boolean degraded = false;

        if (peripheralSliceCount > 0 && peripheralSliceSupplier != null) {
            long afterCoreNanos = clock.monotonicNanos();
            if ((afterCoreNanos - startNanos) > softBudgetNanos) {
                degraded = true;
                deferredRemaining = peripheralSliceCount;
                scheduleSupplementJob(snapshotId, stamp, triggerReason, taskId, targetRef, 0, peripheralSliceCount,
                    peripheralSliceSupplier, afterCoreNanos);
            } else {
                // Capture slices until soft budget would be exceeded, then defer remaining slices
                int captured = 0;
                while (captured < peripheralSliceCount) {
                    SparseTopologySnapshot slice = peripheralSliceSupplier.apply(captured);
                    if (!matches(stamp, slice)) {
                        degraded = true;
                        break;
                    }
                    if (captured == 0) {
                        inlineTopology = slice;
                    } else if (!slice.degradedPartial()) {
                        long now = clock.monotonicNanos();
                        submitSliceSnapshot(snapshotId, stamp, triggerReason, taskId, targetRef, captured,
                            peripheralSliceCount, slice, now - startNanos, startNanos, now, false);
                    }
                    if (slice.degradedPartial()) {
                        degraded = true;
                        deferredRemaining = peripheralSliceCount - captured;
                        scheduleSupplementJob(snapshotId, stamp, triggerReason, taskId, targetRef, captured,
                            peripheralSliceCount, peripheralSliceSupplier, startNanos);
                        break;
                    }
                    captured++;
                    long now = clock.monotonicNanos();
                    if (captured < peripheralSliceCount && (now - startNanos) > softBudgetNanos) {
                        degraded = true;
                        deferredRemaining = peripheralSliceCount - captured;
                        scheduleSupplementJob(snapshotId, stamp, triggerReason, taskId, targetRef, captured,
                            peripheralSliceCount, peripheralSliceSupplier, now);
                        break;
                    }
                }
            }
        }

        long totalDuration = Math.max(0L, clock.monotonicNanos() - startNanos);
        if (totalDuration > softBudgetNanos) {
            degraded = true;
        }

        Map<String, String> meta = new LinkedHashMap<String, String>();
        meta.put("captureRadiusBlocks", Integer.toString(captureRadiusBlocks));
        meta.put("topologyState", deferredRemaining > 0 ? "PENDING" : inlineTopology == null ? "UNAVAILABLE" : "COMPLETE");
        if (deferredRemaining > 0) {
            meta.put("deferredPeripheralSlices", Integer.toString(deferredRemaining));
        }

        FieldSnapshotRequest primaryReq = buildRequest(
            snapshotId,
            stamp,
            triggerReason,
            taskId,
            targetRef,
            core,
            inlineTopology,
            null,
            totalDuration,
            degraded,
            deferredRemaining > 0 ? Long.valueOf(startNanos) : null,
            deferredRemaining > 0 ? Long.valueOf(clock.monotonicNanos()) : null,
            meta);
        sink.submitSnapshot(primaryReq);
        return new CaptureResult(snapshotId, false, degraded, deferredRemaining, totalDuration);
    }

    /**
     * Starts a player-triggered multi-frame export of all loaded chunks, protecting the target
     * archive directory from rolling retention cleanup until completion or cancellation (D02).
     */
    public boolean startFullChunkExport(
        String exportId,
        SnapshotStamp initialStamp,
        TaskId taskId,
        int totalChunks,
        IntFunction<SparseTopologySnapshot> chunkTopologySupplier) {
        Objects.requireNonNull(exportId, "exportId");
        Objects.requireNonNull(initialStamp, "initialStamp");
        Objects.requireNonNull(chunkTopologySupplier, "chunkTopologySupplier");
        if (totalChunks <= 0 || activeChunkExport != null) {
            return false;
        }
        Optional<String> dirStr = taskId != null
            ? sink.taskArchiveDirectoryPath(taskId)
            : sink.activeLogDirectoryPath();
        Path protectedDir = dirStr.isPresent() ? Paths.get(dirStr.get()) : null;
        if (protectedDir != null) {
            sink.beginArchiveExport(protectedDir);
        }
        activeChunkExport = new ActiveChunkExportJob(
            exportId,
            initialStamp,
            taskId,
            protectedDir,
            totalChunks,
            chunkTopologySupplier,
            clock.monotonicNanos());
        return true;
    }

    /**
     * Advances deferred peripheral supplement captures and any active full-chunk export by one
     * client frame, strictly respecting the 5 ms soft budget per frame.
     */
    public FrameWorkSummary tickPendingWork() {
        return tickPendingWork(Long.MAX_VALUE);
    }

    /** Pass the client tick when capture and frame advancement run in the same event loop. */
    public FrameWorkSummary tickPendingWork(long clientTick) {
        long frameStart = clock.monotonicNanos();
        int supplementSlicesProcessed = 0;
        int exportChunksProcessed = 0;

        while (!pendingSupplements.isEmpty()) {
            PendingSupplementJob job = pendingSupplements.get(0);
            if (clientTick != Long.MAX_VALUE && clientTick <= job.lastAttemptTick) break;
            if (!sink.ownsSession(job.stamp.sessionId())) {
                pendingSupplements.remove(0);
                continue;
            }
            long sliceStart = clock.monotonicNanos();
            if (sliceStart - job.supplementStartNanos >= MAX_SUPPLEMENT_AGE_NANOS
                || job.partialAttempts >= MAX_PARTIAL_ATTEMPTS) {
                pendingSupplements.remove(0);
                reportSupplement(job, "SNAPSHOT_SUPPLEMENT_TIMEOUT", "外围拓扑补采已超时");
                continue;
            }
            SparseTopologySnapshot slice;
            try {
                slice = job.sliceSupplier.apply(job.nextSliceIndex);
            } catch (RuntimeException | LinkageError failure) {
                pendingSupplements.remove(job);
                reportSupplement(job, "SNAPSHOT_SUPPLEMENT_FAILED", "外围拓扑补采异常 " + failure.getClass().getName());
                break;
            }
            long sliceEnd = clock.monotonicNanos();
            if (pendingSupplements.isEmpty() || pendingSupplements.get(0) != job) break;
            if (!matches(job.stamp, slice)) {
                pendingSupplements.remove(0);
                reportSupplement(job, "SNAPSHOT_SUPPLEMENT_MISSING", "补采数据不可用或现场已变更");
            } else if (slice.degradedPartial()) {
                job.lastAttemptTick = clientTick;
                job.partialAttempts++;
                // Do not retry the same incomplete capture in this frame or starve other targets.
                pendingSupplements.remove(0);
                pendingSupplements.add(job);
                break;
            } else {
                submitSliceSnapshot(
                    job.primarySnapshotId,
                    job.stamp,
                    job.triggerReason,
                    job.taskId,
                    job.targetRef,
                    job.nextSliceIndex,
                    job.totalSlices,
                    slice,
                    Math.max(0L, sliceEnd - sliceStart),
                    job.supplementStartNanos,
                    sliceEnd,
                    true);
                job.nextSliceIndex++;
                job.partialAttempts = 0;
                supplementSlicesProcessed++;
                if (job.nextSliceIndex >= job.totalSlices) {
                    pendingSupplements.remove(0);
                }
            }
            if ((clock.monotonicNanos() - frameStart) >= softBudgetNanos) {
                break;
            }
        }

        if (activeChunkExport != null && (supplementSlicesProcessed == 0 || (clock.monotonicNanos() - frameStart) < softBudgetNanos)) {
            ActiveChunkExportJob job = activeChunkExport;
            while (job.nextChunkIndex < job.totalChunks) {
                long chunkStart = clock.monotonicNanos();
                SparseTopologySnapshot chunkTopo = job.chunkSupplier.apply(job.nextChunkIndex);
                long chunkEnd = clock.monotonicNanos();
                if (chunkTopo != null) {
                    Map<String, String> meta = new LinkedHashMap<String, String>();
                    meta.put("exportId", job.exportId);
                    meta.put("chunkSliceIndex", Integer.toString(job.nextChunkIndex));
                    meta.put("totalChunkSlices", Integer.toString(job.totalChunks));
                    meta.put("exportMode", "FULL_LOADED_CHUNKS_MULTI_FRAME");

                    FieldSnapshotRequest.Builder builder = FieldSnapshotRequest.builder(
                        job.exportId + "-chunk-" + job.nextChunkIndex,
                        job.stamp,
                        "MANUAL_FULL_CHUNK_EXPORT")
                        .topology(chunkTopo)
                        .captureDurationNanos(Math.max(0L, chunkEnd - chunkStart))
                        .degradedSampling((chunkEnd - frameStart) > softBudgetNanos)
                        .deferredSupplementWindow(job.exportStartNanos, chunkEnd)
                        .metadata(meta);
                    if (job.taskId != null) {
                        builder.taskId(job.taskId);
                    }
                    sink.submitSnapshot(builder.build());
                }
                job.nextChunkIndex++;
                exportChunksProcessed++;
                if ((clock.monotonicNanos() - frameStart) >= softBudgetNanos) {
                    break;
                }
            }
            if (job.nextChunkIndex >= job.totalChunks) {
                if (job.protectedDir != null) {
                    sink.endArchiveExport(job.protectedDir);
                }
                activeChunkExport = null;
            }
        }

        return new FrameWorkSummary(
            supplementSlicesProcessed,
            exportChunksProcessed,
            !pendingSupplements.isEmpty(),
            activeChunkExport != null);
    }

    /**
     * Cancels any in-flight deferred supplements or chunk exports belonging to an invalidated session.
     */
    public void cancelSessionWork(SessionId invalidatedSessionId) {
        if (invalidatedSessionId == null) {
            return;
        }
        pendingSupplements.removeIf(job -> {
            if (!job.stamp.sessionId().equals(invalidatedSessionId)) return false;
            reportSupplement(job, "SNAPSHOT_SUPPLEMENT_CANCELLED", "会话结束，已取消外围拓扑补采");
            return true;
        });
        if (activeChunkExport != null && activeChunkExport.stamp.sessionId().equals(invalidatedSessionId)) {
            if (activeChunkExport.protectedDir != null) {
                sink.endArchiveExport(activeChunkExport.protectedDir);
            }
            activeChunkExport = null;
        }
    }

    public boolean hasPendingSupplements() {
        return !pendingSupplements.isEmpty();
    }

    private static boolean matches(SnapshotStamp expected, SparseTopologySnapshot slice) {
        return slice != null && expected.sessionId().equals(slice.stamp().sessionId())
            && expected.dimensionId().equals(slice.stamp().dimensionId());
    }

    private void reportSupplement(PendingSupplementJob job, String code, String message) {
        if (!sink.ownsSession(job.stamp.sessionId())) return;
        Map<String, String> details = new LinkedHashMap<>();
        details.put("primarySnapshotId", job.primarySnapshotId);
        details.put("pendingSlices", Integer.toString(job.totalSlices - job.nextSliceIndex));
        details.put("supplementStartNanos", Long.toString(job.supplementStartNanos));
        sink.record(DiagnosticsEvent.builder("supplement-" + job.primarySnapshotId + "-" + code,
            "platform-diagnostics", DiagCategory.DIAGNOSTICS_HEALTH, DiagSeverity.WARN)
            .epochMillis(clock.epochMillis()).monotonicNanos(clock.monotonicNanos())
            .clientTick(job.stamp.clientTick()).sessionId(job.stamp.sessionId()).dimensionId(job.stamp.dimensionId())
            .taskId(job.taskId).reasonCode(code).message(message).details(details).build());
    }

    public boolean isChunkExportInProgress() {
        return activeChunkExport != null;
    }

    private void scheduleSupplementJob(
        String primarySnapshotId,
        SnapshotStamp stamp,
        String triggerReason,
        TaskId taskId,
        TargetRef targetRef,
        int startSliceIndex,
        int totalSlices,
        IntFunction<SparseTopologySnapshot> sliceSupplier,
        long supplementStartNanos) {
        pendingSupplements.add(new PendingSupplementJob(
            primarySnapshotId,
            stamp,
            triggerReason,
            taskId,
            targetRef,
            startSliceIndex,
            totalSlices,
            sliceSupplier,
            supplementStartNanos));
    }

    private void submitSliceSnapshot(
        String primarySnapshotId,
        SnapshotStamp stamp,
        String triggerReason,
        TaskId taskId,
        TargetRef targetRef,
        int sliceIndex,
        int totalSlices,
        SparseTopologySnapshot topologySlice,
        long durationNanos,
        long supplementStartNanos,
        long supplementEndNanos,
        boolean degraded) {
        Map<String, String> meta = new LinkedHashMap<String, String>();
        meta.put("primarySnapshotId", primarySnapshotId);
        meta.put("supplementSliceIndex", Integer.toString(sliceIndex));
        meta.put("supplementTotalSlices", Integer.toString(totalSlices));
        meta.put("topologyState", "COMPLETE");

        FieldSnapshotRequest.Builder builder = FieldSnapshotRequest.builder(
            primarySnapshotId + "-supplement-" + sliceIndex,
            stamp,
            triggerReason + ":DEFERRED_SUPPLEMENT")
            .topology(topologySlice)
            .captureDurationNanos(durationNanos)
            .degradedSampling(degraded)
            .deferredSupplementWindow(supplementStartNanos, supplementEndNanos)
            .metadata(meta);
        if (taskId != null) {
            builder.taskId(taskId);
        }
        if (targetRef != null) {
            builder.targetRef(targetRef);
        }
        sink.submitSnapshot(builder.build());
    }

    private static FieldSnapshotRequest buildRequest(
        String snapshotId,
        SnapshotStamp stamp,
        String triggerReason,
        TaskId taskId,
        TargetRef targetRef,
        CoreFieldEvidence core,
        SparseTopologySnapshot topology,
        String reusedTopologySnapshotId,
        long captureDurationNanos,
        boolean degradedSampling,
        Long supplementStartNanos,
        Long supplementEndNanos,
        Map<String, String> metadata) {
        FieldSnapshotRequest.Builder builder = FieldSnapshotRequest.builder(snapshotId, stamp, triggerReason)
            .captureDurationNanos(captureDurationNanos)
            .degradedSampling(degradedSampling)
            .metadata(metadata);
        if (taskId != null) {
            builder.taskId(taskId);
        }
        if (targetRef != null) {
            builder.targetRef(targetRef);
        }
        if (core.playerState != null) {
            builder.playerState(core.playerState);
        }
        if (core.openWindowState != null) {
            builder.openWindowState(core.openWindowState);
        }
        if (!core.targetTelemetries.isEmpty()) {
            builder.targetTelemetries(core.targetTelemetries);
        }
        if (!core.knownInventories.isEmpty()) {
            builder.knownInventories(core.knownInventories);
        }
        if (topology != null) {
            builder.topology(topology);
        }
        if (reusedTopologySnapshotId != null && !reusedTopologySnapshotId.isEmpty()) {
            builder.reusedTopologySnapshotId(reusedTopologySnapshotId);
        }
        if (supplementStartNanos != null && supplementEndNanos != null) {
            builder.deferredSupplementWindow(supplementStartNanos.longValue(), supplementEndNanos.longValue());
        }
        return builder.build();
    }

    public static final class CoreFieldEvidence {

        private final PlayerFieldState playerState;
        private final OpenWindowFieldState openWindowState;
        private final List<TargetTelemetrySnapshot> targetTelemetries;
        private final List<ContainerInventorySnapshot> knownInventories;

        public CoreFieldEvidence(
            PlayerFieldState playerState,
            OpenWindowFieldState openWindowState,
            List<TargetTelemetrySnapshot> targetTelemetries,
            List<ContainerInventorySnapshot> knownInventories) {
            this.playerState = playerState;
            this.openWindowState = openWindowState;
            this.targetTelemetries = targetTelemetries == null
                ? Collections.<TargetTelemetrySnapshot>emptyList()
                : Collections.unmodifiableList(new ArrayList<TargetTelemetrySnapshot>(targetTelemetries));
            this.knownInventories = knownInventories == null
                ? Collections.<ContainerInventorySnapshot>emptyList()
                : Collections.unmodifiableList(new ArrayList<ContainerInventorySnapshot>(knownInventories));
        }
    }

    public static final class CaptureResult {

        private final String snapshotId;
        private final boolean topologyReused;
        private final boolean degradedSampling;
        private final int deferredPeripheralSlices;
        private final long captureDurationNanos;

        CaptureResult(
            String snapshotId,
            boolean topologyReused,
            boolean degradedSampling,
            int deferredPeripheralSlices,
            long captureDurationNanos) {
            this.snapshotId = snapshotId;
            this.topologyReused = topologyReused;
            this.degradedSampling = degradedSampling;
            this.deferredPeripheralSlices = deferredPeripheralSlices;
            this.captureDurationNanos = captureDurationNanos;
        }

        public String snapshotId() {
            return snapshotId;
        }

        public boolean topologyReused() {
            return topologyReused;
        }

        public boolean degradedSampling() {
            return degradedSampling;
        }

        public int deferredPeripheralSlices() {
            return deferredPeripheralSlices;
        }

        public long captureDurationNanos() {
            return captureDurationNanos;
        }
    }

    public static final class FrameWorkSummary {

        private final int supplementSlicesProcessed;
        private final int exportChunksProcessed;
        private final boolean hasMoreSupplements;
        private final boolean hasMoreExportChunks;

        FrameWorkSummary(
            int supplementSlicesProcessed,
            int exportChunksProcessed,
            boolean hasMoreSupplements,
            boolean hasMoreExportChunks) {
            this.supplementSlicesProcessed = supplementSlicesProcessed;
            this.exportChunksProcessed = exportChunksProcessed;
            this.hasMoreSupplements = hasMoreSupplements;
            this.hasMoreExportChunks = hasMoreExportChunks;
        }

        public int supplementSlicesProcessed() {
            return supplementSlicesProcessed;
        }

        public int exportChunksProcessed() {
            return exportChunksProcessed;
        }

        public boolean hasMoreSupplements() {
            return hasMoreSupplements;
        }

        public boolean hasMoreExportChunks() {
            return hasMoreExportChunks;
        }
    }

    private static final class PendingSupplementJob {

        private final String primarySnapshotId;
        private final SnapshotStamp stamp;
        private final String triggerReason;
        private final TaskId taskId;
        private final TargetRef targetRef;
        private int nextSliceIndex;
        private final int totalSlices;
        private final IntFunction<SparseTopologySnapshot> sliceSupplier;
        private final long supplementStartNanos;
        private long lastAttemptTick;
        private int partialAttempts;

        private PendingSupplementJob(
            String primarySnapshotId,
            SnapshotStamp stamp,
            String triggerReason,
            TaskId taskId,
            TargetRef targetRef,
            int startSliceIndex,
            int totalSlices,
            IntFunction<SparseTopologySnapshot> sliceSupplier,
            long supplementStartNanos) {
            this.primarySnapshotId = primarySnapshotId;
            this.stamp = stamp;
            this.triggerReason = triggerReason;
            this.taskId = taskId;
            this.targetRef = targetRef;
            this.nextSliceIndex = startSliceIndex;
            this.totalSlices = totalSlices;
            this.sliceSupplier = sliceSupplier;
            this.supplementStartNanos = supplementStartNanos;
            this.lastAttemptTick = stamp.clientTick();
        }
    }

    private static final class ActiveChunkExportJob {

        private final String exportId;
        private final SnapshotStamp stamp;
        private final TaskId taskId;
        private final Path protectedDir;
        private int nextChunkIndex;
        private final int totalChunks;
        private final IntFunction<SparseTopologySnapshot> chunkSupplier;
        private final long exportStartNanos;

        private ActiveChunkExportJob(
            String exportId,
            SnapshotStamp stamp,
            TaskId taskId,
            Path protectedDir,
            int totalChunks,
            IntFunction<SparseTopologySnapshot> chunkSupplier,
            long exportStartNanos) {
            this.exportId = exportId;
            this.stamp = stamp;
            this.taskId = taskId;
            this.protectedDir = protectedDir;
            this.totalChunks = totalChunks;
            this.chunkSupplier = chunkSupplier;
            this.exportStartNanos = exportStartNanos;
        }
    }
}
