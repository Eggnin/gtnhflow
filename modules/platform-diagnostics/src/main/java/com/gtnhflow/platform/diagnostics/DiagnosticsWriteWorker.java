package com.gtnhflow.platform.diagnostics;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.zip.GZIPOutputStream;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Single-threaded asynchronous black-box writer owning all disk IO, JSON serialization, GZIP
 * compression, integrity status markers, crash-incomplete scanning, write-failure circuit breaking,
 * and rolling retention enforcement.
 */
final class DiagnosticsWriteWorker {

    private static final String WORLD_SESSIONS_DIR = "world-sessions";
    private static final String TASK_SESSIONS_DIR = "sessions";
    private static final String TIMELINE_FILE = "timeline.jsonl";
    private static final String SNAPSHOTS_DIR = "snapshots";
    private static final String SUMMARY_FILE = "summary.md";

    private final DiagnosticsConfig config;
    private final DiagnosticsFileSystem fileSystem;
    private final DiagnosticsClock clock;
    private final DiagnosticsHealthListener healthListener;
    private final ArchivePathSanitizer pathSanitizer;
    private final LongSupplier nextSessionSequence;
    private final DiagnosticsJsonCodec codec;
    private final RootCauseAnalyzer rootCauseAnalyzer;
    private final SummaryMarkdownRenderer summaryRenderer;
    private final ArchiveRetentionManager retentionManager;
    private final FaultGapBuffer faultGapBuffer;
    private final DirectoryTracker directoryTracker;

    private final ReentrantLock queueLock = new ReentrantLock();
    private final Condition notEmpty = queueLock.newCondition();
    private final ArrayDeque<WriteCommand> queue = new ArrayDeque<WriteCommand>();
    private int queuedDataItems;
    private long queuedDataBytes;
    private boolean shutdownRequested;

    private volatile DiagnosticsHealthState healthState = DiagnosticsHealthState.HEALTHY;
    private volatile String lastErrorSummary = "";
    private volatile long lastWriteFailureEpochMillis;
    private volatile boolean workerStopped;

    // Worker-thread-only state
    private ArchiveMetadata activeWorldArchive;
    private final Map<TaskId, ArchiveMetadata> activeTaskArchives = new HashMap<TaskId, ArchiveMetadata>();
    private final Set<TaskId> sealedTaskIds = new HashSet<TaskId>();
    private final Set<Path> incompleteProtectedDirs = new HashSet<Path>();

    private final Thread workerThread;

    DiagnosticsWriteWorker(
        DiagnosticsConfig config,
        DiagnosticsFileSystem fileSystem,
        DiagnosticsClock clock,
        DiagnosticsHealthListener healthListener,
        ArchivePathSanitizer pathSanitizer,
        LongSupplier nextSessionSequence,
        DirectoryTracker directoryTracker) {
        this.config = config;
        this.fileSystem = fileSystem;
        this.clock = clock;
        this.healthListener = healthListener;
        this.pathSanitizer = pathSanitizer;
        this.nextSessionSequence = nextSessionSequence;
        this.codec = new DiagnosticsJsonCodec();
        this.rootCauseAnalyzer = new RootCauseAnalyzer();
        this.summaryRenderer = new SummaryMarkdownRenderer(config.timestampZone());
        this.retentionManager = new ArchiveRetentionManager(config, fileSystem, codec);
        this.faultGapBuffer = new FaultGapBuffer(config.faultBufferCapacity());
        this.directoryTracker = directoryTracker;

        enqueueControl(new StartupScanCommand());

        this.workerThread = new Thread(new Runnable() {

            @Override
            public void run() {
                runLoop();
            }
        }, "gtnhflow-diagnostics-writer");
        this.workerThread.setDaemon(true);
        this.workerThread.start();
    }

    boolean enqueueData(WriteCommand command, boolean priorityTail, long sequenceForGap) {
        DiagnosticsHealthSnapshot alertSnapshot = null;
        boolean accepted = false;
        queueLock.lock();
        try {
            if (shutdownRequested) {
                if (sequenceForGap > 0L) {
                    faultGapBuffer.recordGap(sequenceForGap);
                }
            } else if (healthState == DiagnosticsHealthState.WRITE_FAILED && !priorityTail) {
                if (sequenceForGap > 0L) {
                    faultGapBuffer.recordGap(sequenceForGap);
                }
            } else {
                int nextItems = queuedDataItems + 1;
                long nextBytes = queuedDataBytes + command.estimatedBytes;

                boolean overHardCap = nextItems > config.queueCapacityEvents() || nextBytes > config.maxQueuedBytes();
                boolean overHighWatermark = nextItems >= config.highWatermarkEvents()
                    || nextBytes >= config.highWatermarkBytes();

                if (overHardCap) {
                    if (sequenceForGap > 0L) {
                        faultGapBuffer.recordGap(sequenceForGap);
                    }
                    if (healthState == DiagnosticsHealthState.HEALTHY) {
                        healthState = DiagnosticsHealthState.DEGRADED_HIGH_WATERMARK;
                        lastErrorSummary = "Diagnostics queue full; recording gaps into fault buffer";
                        alertSnapshot = snapshotHealthLocked();
                    }
                } else if (overHighWatermark) {
                    if (healthState == DiagnosticsHealthState.HEALTHY) {
                        healthState = DiagnosticsHealthState.DEGRADED_HIGH_WATERMARK;
                        lastErrorSummary = "Diagnostics queue reached high watermark";
                        alertSnapshot = snapshotHealthLocked();
                    }
                    if (priorityTail) {
                        queue.addLast(command);
                        queuedDataItems = nextItems;
                        queuedDataBytes = nextBytes;
                        notEmpty.signal();
                        accepted = true;
                    } else if (sequenceForGap > 0L) {
                        faultGapBuffer.recordGap(sequenceForGap);
                    }
                } else {
                    queue.addLast(command);
                    queuedDataItems = nextItems;
                    queuedDataBytes = nextBytes;
                    notEmpty.signal();
                    accepted = true;
                }
            }
        } finally {
            queueLock.unlock();
        }

        if (alertSnapshot != null) {
            notifyHealthListenerSafely(alertSnapshot);
        }
        return accepted;
    }

    void markSessionSequenceBoundary() {
        faultGapBuffer.markSessionBoundary();
    }

    void enqueueControl(WriteCommand command) {
        queueLock.lock();
        try {
            if (shutdownRequested && !(command instanceof FlushCommand)) {
                return;
            }
            queue.addLast(command);
            notEmpty.signal();
        } finally {
            queueLock.unlock();
        }
    }

    DiagnosticsHealthSnapshot health() {
        queueLock.lock();
        try {
            return snapshotHealthLocked();
        } finally {
            queueLock.unlock();
        }
    }

    int queuedEventsCount() {
        queueLock.lock();
        try {
            return queuedDataItems;
        } finally {
            queueLock.unlock();
        }
    }

    boolean flush(long timeoutMillis) {
        if (workerStopped) {
            return true;
        }
        CountDownLatch latch = new CountDownLatch(1);
        enqueueControl(new FlushCommand(latch));
        try {
            return latch.await(Math.max(1L, timeoutMillis), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    void shutdown(long timeoutMillis) {
        CountDownLatch doneLatch = new CountDownLatch(1);
        queueLock.lock();
        try {
            if (shutdownRequested) {
                return;
            }
            shutdownRequested = true;
            queue.addLast(new ShutdownCommand(doneLatch));
            notEmpty.signalAll();
        } finally {
            queueLock.unlock();
        }
        try {
            doneLatch.await(Math.max(1L, timeoutMillis), TimeUnit.MILLISECONDS);
            workerThread.join(Math.max(1L, timeoutMillis));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private DiagnosticsHealthSnapshot snapshotHealthLocked() {
        return new DiagnosticsHealthSnapshot(
            healthState,
            queuedDataItems,
            config.queueCapacityEvents(),
            faultGapBuffer.totalGappedEvents(),
            lastErrorSummary);
    }

    private void runLoop() {
        try {
            while (true) {
                WriteCommand cmd = pollNextCommand();
                if (cmd == null) {
                    continue;
                }
                if (cmd instanceof ShutdownCommand) {
                    handleShutdown((ShutdownCommand) cmd);
                    return;
                }
                executeCommandSafely(cmd);
            }
        } finally {
            workerStopped = true;
        }
    }

    private WriteCommand pollNextCommand() {
        DiagnosticsHealthSnapshot recoveredSnapshot = null;
        WriteCommand cmd;
        queueLock.lock();
        try {
            while (queue.isEmpty()) {
                try {
                    notEmpty.await();
                } catch (InterruptedException ignored) {
                    // Continue draining until explicit ShutdownCommand arrives
                }
            }
            cmd = queue.pollFirst();
            if (cmd != null && cmd.countsTowardDataBudget) {
                queuedDataItems = Math.max(0, queuedDataItems - 1);
                queuedDataBytes = Math.max(0L, queuedDataBytes - cmd.estimatedBytes);
                if (healthState == DiagnosticsHealthState.DEGRADED_HIGH_WATERMARK
                    && queuedDataItems <= config.lowWatermarkEvents()
                    && queuedDataBytes <= config.highWatermarkBytes() / 2L) {
                    healthState = DiagnosticsHealthState.HEALTHY;
                    lastErrorSummary = "";
                    recoveredSnapshot = snapshotHealthLocked();
                }
            }
        } finally {
            queueLock.unlock();
        }
        if (recoveredSnapshot != null) {
            notifyHealthListenerSafely(recoveredSnapshot);
        }
        return cmd;
    }

    private void executeCommandSafely(WriteCommand cmd) {
        try {
            if (cmd instanceof StartupScanCommand) {
                handleStartupScan();
            } else if (cmd instanceof OpenWorldSessionCommand) {
                handleOpenWorldSession((OpenWorldSessionCommand) cmd);
            } else if (cmd instanceof CloseWorldSessionCommand) {
                handleCloseWorldSession((CloseWorldSessionCommand) cmd);
            } else if (cmd instanceof OpenTaskArchiveCommand) {
                handleOpenTaskArchive((OpenTaskArchiveCommand) cmd);
            } else if (cmd instanceof CloseTaskArchiveCommand) {
                handleCloseTaskArchive((CloseTaskArchiveCommand) cmd);
            } else if (cmd instanceof RecordEventCommand) {
                handleRecordEvent((RecordEventCommand) cmd);
            } else if (cmd instanceof WriteSnapshotCommand) {
                handleWriteSnapshot((WriteSnapshotCommand) cmd);
            } else if (cmd instanceof ProbeRecoveryCommand) {
                handleProbeRecovery();
            } else if (cmd instanceof FlushCommand) {
                flushOpenWritersQuietly();
                ((FlushCommand) cmd).latch.countDown();
            }
        } catch (IOException ioe) {
            onDiskWriteFailure(ioe, cmd.gapSequenceNumber, null);
            if (cmd instanceof FlushCommand) {
                ((FlushCommand) cmd).latch.countDown();
            }
        } catch (RuntimeException re) {
            onDiskWriteFailure(new IOException("Unexpected diagnostics writer error: " + re.getMessage(), re),
                cmd.gapSequenceNumber, null);
            if (cmd instanceof FlushCommand) {
                ((FlushCommand) cmd).latch.countDown();
            }
        }
    }

    private void handleStartupScan() throws IOException {
        Path worldRoot = config.rootDirectory().resolve(WORLD_SESSIONS_DIR);
        Path taskRoot = config.rootDirectory().resolve(TASK_SESSIONS_DIR);
        scanTierForIncomplete(worldRoot, "WORLD_SESSION");
        scanTierForIncomplete(taskRoot, "TASK_ARCHIVE");
    }

    private void scanTierForIncomplete(Path tierRoot, String archiveType) throws IOException {
        if (!fileSystem.isDirectory(tierRoot)) {
            return;
        }
        List<Path> dirs = fileSystem.listDirectories(tierRoot);
        long now = clock.epochMillis();
        for (Path dir : dirs) {
            Path normalized = dir.toAbsolutePath().normalize();
            Path statusFile = normalized.resolve(ArchiveRetentionManager.STATUS_FILE_NAME);
            boolean needsIncompleteMark = false;
            String entityId = normalized.getFileName().toString();
            String parentSessionId = "";
            long openedAt = 0L;
            long eventCount = 0L;
            long gappedCount = 0L;

            if (!fileSystem.exists(statusFile)) {
                needsIncompleteMark = true;
            } else {
                String raw = new String(fileSystem.readBytes(statusFile), StandardCharsets.UTF_8);
                JsonObject obj = codec.parseJsonObjectOrNull(raw);
                if (obj == null) {
                    needsIncompleteMark = true;
                } else {
                    String status = jsonString(obj, "status", "");
                    entityId = jsonString(obj, "entityId", entityId);
                    parentSessionId = jsonString(obj, "parentSessionId", "");
                    openedAt = jsonLong(obj, "openedAtEpochMillis", 0L);
                    eventCount = jsonLong(obj, "eventCount", 0L);
                    gappedCount = jsonLong(obj, "gappedEventsCount", 0L);
                    if ("OPEN".equals(status) || status.isEmpty()) {
                        needsIncompleteMark = true;
                    } else if ("INCOMPLETE".equals(status)) {
                        incompleteProtectedDirs.add(normalized);
                    }
                }
            }

            if (needsIncompleteMark) {
                incompleteProtectedDirs.add(normalized);
                String statusJson = codec.encodeArchiveStatus(
                    "INCOMPLETE",
                    archiveType,
                    entityId,
                    parentSessionId,
                    openedAt,
                    Long.valueOf(now),
                    eventCount,
                    gappedCount,
                    "",
                    true,
                    true,
                    "UNEXPECTED_SHUTDOWN_DETECTED");
                fileSystem.writeBytes(statusFile, statusJson.getBytes(StandardCharsets.UTF_8));

                if ("TASK_ARCHIVE".equals(archiveType)) {
                    Path summaryPath = normalized.resolve(SUMMARY_FILE);
                    if (!fileSystem.exists(summaryPath)) {
                        String banner = summaryRenderer.renderIncompleteCrashBanner(entityId, now);
                        fileSystem.writeBytes(summaryPath, banner.getBytes(StandardCharsets.UTF_8));
                    }
                }
            }
        }
    }

    private void handleOpenWorldSession(OpenWorldSessionCommand cmd) throws IOException {
        if (activeWorldArchive != null) {
            finalizeArchive(activeWorldArchive, "REPLACED_BY_NEW_SESSION", cmd.epochMillis, null, null, null);
            activeWorldArchive = null;
        }
        Path resolvedDir = resolveUniqueFreshDirectory(cmd.plannedDirectory);
        directoryTracker.updateWorldSessionDirectory(cmd.sessionId, resolvedDir);

        ArchiveMetadata meta = new ArchiveMetadata(
            "WORLD_SESSION",
            cmd.sessionId.value(),
            "",
            "",
            "",
            cmd.epochMillis,
            resolvedDir,
            false);
        activeWorldArchive = meta;

        if (!ensureWritableOrRecordGap(0L, meta)) {
            return;
        }

        fileSystem.createDirectories(resolvedDir);
        fileSystem.createDirectories(resolvedDir.resolve(SNAPSHOTS_DIR));
        writeOpenStatusMarker(meta);
        openTimelineWriter(meta);
        writePendingGapRecoveryIfNeeded();
    }

    private void handleCloseWorldSession(CloseWorldSessionCommand cmd) throws IOException {
        if (activeWorldArchive == null) {
            return;
        }
        if (cmd.sessionId != null && !activeWorldArchive.entityId().equals(cmd.sessionId.value())) {
            return;
        }
        writePendingGapRecoveryIfNeeded();
        ArchiveMetadata closing = activeWorldArchive;
        activeWorldArchive = null;
        finalizeArchive(closing, cmd.reason, cmd.epochMillis, null, null, null);
        runRetentionSafely();
    }

    private void handleOpenTaskArchive(OpenTaskArchiveCommand cmd) throws IOException {
        Path resolvedDir = resolveUniqueFreshDirectory(cmd.plannedDirectory);
        directoryTracker.updateTaskDirectory(cmd.taskId, resolvedDir);
        sealedTaskIds.remove(cmd.taskId);

        ArchiveMetadata meta = new ArchiveMetadata(
            "TASK_ARCHIVE",
            cmd.taskId.value(),
            cmd.sessionId.value(),
            cmd.pluginId,
            cmd.title,
            cmd.epochMillis,
            resolvedDir,
            true);
        activeTaskArchives.put(cmd.taskId, meta);

        if (!ensureWritableOrRecordGap(0L, meta)) {
            return;
        }

        fileSystem.createDirectories(resolvedDir);
        fileSystem.createDirectories(resolvedDir.resolve(SNAPSHOTS_DIR));
        writeOpenStatusMarker(meta);
        openTimelineWriter(meta);
        writePendingGapRecoveryIfNeeded();
    }

    private void handleCloseTaskArchive(CloseTaskArchiveCommand cmd) throws IOException {
        writePendingGapRecoveryIfNeeded();
        ArchiveMetadata meta = activeTaskArchives.remove(cmd.taskId);
        sealedTaskIds.add(cmd.taskId);
        if (meta == null) {
            return;
        }
        finalizeArchive(meta, cmd.rootCauseCode, cmd.epochMillis, cmd.terminalState, cmd.rootCauseCode, cmd.summaryText);
        runRetentionSafely();
    }

    private void handleRecordEvent(RecordEventCommand cmd) throws IOException {
        DiagnosticsEvent event = cmd.event;
        ArchiveMetadata target = null;
        boolean lateReceiptForSealedTask = false;

        if (event.taskId().isPresent()) {
            TaskId taskId = event.taskId().get();
            ArchiveMetadata activeTask = activeTaskArchives.get(taskId);
            if (activeTask != null) {
                target = activeTask;
            } else if (sealedTaskIds.contains(taskId)) {
                // Spec §1: late receipts for sealed tasks MUST NOT reopen or modify old task conclusions;
                // route to active world session instead.
                lateReceiptForSealedTask = true;
                target = activeWorldArchive;
            } else {
                target = activeWorldArchive;
            }
        } else {
            target = activeWorldArchive;
        }

        if (target == null) {
            return;
        }

        if (!ensureWritableOrRecordGap(cmd.authoritativeSequence, target)) {
            return;
        }

        writePendingGapRecoveryIfNeeded();

        long archiveSeq = target.nextArchiveSequence();
        String jsonLine = codec.encodeEventLine(
            event,
            cmd.authoritativeSequence,
            archiveSeq,
            lateReceiptForSealedTask);

        try {
            appendLineToArchive(target, jsonLine);
            target.trackEventForSummary(event, cmd.authoritativeSequence);
        } catch (IOException ioe) {
            onDiskWriteFailure(ioe, cmd.authoritativeSequence, target);
        }
    }

    private void handleWriteSnapshot(WriteSnapshotCommand cmd) throws IOException {
        FieldSnapshotRequest snapshot = cmd.snapshot;
        ArchiveMetadata target = null;
        if (snapshot.taskId().isPresent()) {
            target = activeTaskArchives.get(snapshot.taskId().get());
        }
        if (target == null) {
            target = activeWorldArchive;
        }
        if (target == null) {
            return;
        }

        if (!ensureWritableOrRecordGap(cmd.gapSequenceNumber, target)) {
            return;
        }

        writePendingGapRecoveryIfNeeded();

        String safeSnapshotName = pathSanitizer.sanitizeIdForFilename(snapshot.snapshotId(), "snapshot");
        Path snapshotsDir = target.directory().resolve(SNAPSHOTS_DIR);
        Path snapshotFile = snapshotsDir.resolve(safeSnapshotName + ".json.gz");

        String json = codec.encodeFieldSnapshot(
            snapshot,
            cmd.topologyThrottled,
            cmd.effectiveReusedTopologyId,
            config.softCaptureBudgetNanos(),
            cmd.softBudgetExceeded,
            cmd.effectiveDegradedSampling);

        try {
            byte[] gzBytes = gzipUtf8(json);
            fileSystem.createDirectories(snapshotsDir);
            fileSystem.writeBytes(snapshotFile, gzBytes);

            StringBuilder summary = new StringBuilder();
            summary.append("`snapshots/").append(safeSnapshotName).append(".json.gz`")
                .append("（触发：`").append(snapshot.triggerReason()).append("`")
                .append("，耗时 `").append(String.format(java.util.Locale.ROOT, "%.2f", snapshot.captureDurationNanos() / 1_000_000.0)).append(" ms`");
            if (cmd.effectiveDegradedSampling) {
                summary.append("，已触发 5 ms 软预算降级采样");
            }
            if (cmd.topologyThrottled && cmd.effectiveReusedTopologyId != null && !cmd.effectiveReusedTopologyId.isEmpty()) {
                summary.append("，复用拓扑 `").append(cmd.effectiveReusedTopologyId).append("`");
            }
            summary.append("）");
            target.addSnapshotSummary(summary.toString());
        } catch (IOException ioe) {
            onDiskWriteFailure(ioe, cmd.gapSequenceNumber, target);
        }
    }

    private void handleProbeRecovery() {
        if (healthState != DiagnosticsHealthState.WRITE_FAILED) {
            return;
        }
        attemptRecovery(true);
    }

    private void handleShutdown(ShutdownCommand cmd) {
        try {
            flushOpenWritersQuietly();
            closeAllWritersQuietly();
        } finally {
            cmd.doneLatch.countDown();
        }
    }

    private boolean ensureWritableOrRecordGap(long sequenceNumber, ArchiveMetadata affectedArchive) {
        if (healthState != DiagnosticsHealthState.WRITE_FAILED) {
            return true;
        }
        long now = clock.epochMillis();
        boolean cooldownElapsed = (now - lastWriteFailureEpochMillis) >= config.writeRecoveryCooldownMs();
        if (cooldownElapsed && attemptRecovery(false)) {
            return true;
        }
        if (sequenceNumber > 0L) {
            faultGapBuffer.recordGap(sequenceNumber);
        }
        if (affectedArchive != null) {
            affectedArchive.markGap(1L);
        }
        return false;
    }

    private boolean attemptRecovery(boolean forceProbe) {
        if (!forceProbe && healthState != DiagnosticsHealthState.WRITE_FAILED) {
            return true;
        }
        ArchiveMetadata probeArchive = activeWorldArchive;
        if (probeArchive == null && !activeTaskArchives.isEmpty()) {
            probeArchive = activeTaskArchives.values().iterator().next();
        }
        try {
            if (probeArchive != null) {
                fileSystem.createDirectories(probeArchive.directory());
                fileSystem.createDirectories(probeArchive.directory().resolve(SNAPSHOTS_DIR));
                writeOpenStatusMarker(probeArchive);
                openTimelineWriter(probeArchive);
            } else {
                fileSystem.createDirectories(config.rootDirectory());
            }
        } catch (IOException ioe) {
            lastWriteFailureEpochMillis = clock.epochMillis();
            return false;
        }

        String previousError = lastErrorSummary;
        DiagnosticsHealthSnapshot recoveredSnapshot;
        queueLock.lock();
        try {
            if (queuedDataItems >= config.highWatermarkEvents() || queuedDataBytes >= config.highWatermarkBytes()) {
                healthState = DiagnosticsHealthState.DEGRADED_HIGH_WATERMARK;
                lastErrorSummary = "Disk recovered but queue still at high watermark";
            } else {
                healthState = DiagnosticsHealthState.HEALTHY;
                lastErrorSummary = "";
            }
            recoveredSnapshot = snapshotHealthLocked();
        } finally {
            queueLock.unlock();
        }

        writeGapRecoveryNotice(previousError);
        notifyHealthListenerSafely(recoveredSnapshot);
        return true;
    }

    private void writePendingGapRecoveryIfNeeded() {
        if (!faultGapBuffer.hasPendingIntervals() || healthState == DiagnosticsHealthState.WRITE_FAILED) {
            return;
        }
        writeGapRecoveryNotice(lastErrorSummary);
    }

    private void writeGapRecoveryNotice(String previousError) {
        FaultGapBuffer.DrainResult drained = faultGapBuffer.drainPendingIntervals();
        if (drained.intervals().isEmpty()) {
            return;
        }
        String formattedIntervals = FaultGapBuffer.formatIntervals(drained.intervals());
        Map<String, String> details = new LinkedHashMap<String, String>();
        details.put("gapIntervals", formattedIntervals);
        details.put("cumulativeGappedEvents", Long.toString(drained.cumulativeGappedEvents()));
        details.put("overflowedIntervalMerges", Long.toString(drained.overflowedMerges()));
        details.put("autoResumeOldTasks", "false");
        if (previousError != null && !previousError.isEmpty()) {
            details.put("previousError", previousError);
        }

        DiagnosticsEvent recoveryEvent = DiagnosticsEvent.builder(
            "diag-gap-recovery-" + clock.epochMillis(),
            "platform-diagnostics",
            DiagCategory.DIAGNOSTICS_HEALTH,
            DiagSeverity.WARN)
            .epochMillis(clock.epochMillis())
            .monotonicNanos(clock.monotonicNanos())
            .reasonCode("DIAGNOSTICS_GAP_RECONCILED")
            .message("黑匣子记录恢复，已补记缺失序号区间，不自动续跑旧任务")
            .details(details)
            .build();

        if (activeWorldArchive != null) {
            try {
                long authoritativeSeq = nextSessionSequence.getAsLong();
                long archiveSeq = activeWorldArchive.nextArchiveSequence();
                String line = codec.encodeEventLine(recoveryEvent, authoritativeSeq, archiveSeq, false);
                appendLineToArchive(activeWorldArchive, line);
            } catch (IOException ioe) {
                onDiskWriteFailure(ioe, 0L, activeWorldArchive);
            }
        }
        for (ArchiveMetadata taskArchive : activeTaskArchives.values()) {
            if (taskArchive.hasGaps()) {
                try {
                    long authoritativeSeq = nextSessionSequence.getAsLong();
                    long archiveSeq = taskArchive.nextArchiveSequence();
                    String line = codec.encodeEventLine(recoveryEvent, authoritativeSeq, archiveSeq, false);
                    appendLineToArchive(taskArchive, line);
                } catch (IOException ioe) {
                    onDiskWriteFailure(ioe, 0L, taskArchive);
                }
            }
        }
    }

    private void finalizeArchive(
        ArchiveMetadata meta,
        String reason,
        long closedAtEpochMillis,
        TaskState terminalState,
        String rootCauseCode,
        String summaryText) {
        closeWriterQuietly(meta);
        if (healthState == DiagnosticsHealthState.WRITE_FAILED) {
            meta.markGap(1L);
            return;
        }
        try {
            fileSystem.createDirectories(meta.directory());
            boolean hasGaps = meta.hasGaps();
            String gapSummary = hasGaps ? ("gappedEvents=" + meta.gappedEventsCount()) : "";

            if ("TASK_ARCHIVE".equals(meta.archiveType())) {
                TaskState effectiveState = terminalState != null ? terminalState : TaskState.CANCELLED;
                RootCauseAnalysis analysis = rootCauseAnalyzer.analyze(
                    meta.recordedEventsForSummary(),
                    effectiveState,
                    rootCauseCode,
                    summaryText);
                String md = summaryRenderer.renderTaskSummary(
                    meta,
                    effectiveState,
                    closedAtEpochMillis,
                    analysis,
                    meta.recordedEventsForSummary(),
                    meta.authoritativeSequencesByEventId(),
                    meta.snapshotSummaries(),
                    hasGaps,
                    gapSummary);
                fileSystem.writeBytes(meta.directory().resolve(SUMMARY_FILE), md.getBytes(StandardCharsets.UTF_8));
            }

            boolean unresolvedFault = directoryTracker.isUnresolvedFault(meta.entityId())
                || (terminalState == TaskState.FAILED && hasGaps);
            String status = hasGaps ? "COMPLETE_WITH_GAPS" : "COMPLETE";
            String statusJson = codec.encodeArchiveStatus(
                status,
                meta.archiveType(),
                meta.entityId(),
                meta.parentSessionId(),
                meta.openedAtEpochMillis(),
                Long.valueOf(closedAtEpochMillis),
                meta.eventCount(),
                meta.gappedEventsCount(),
                gapSummary,
                hasGaps,
                unresolvedFault,
                reason);
            fileSystem.writeBytes(
                meta.directory().resolve(ArchiveRetentionManager.STATUS_FILE_NAME),
                statusJson.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ioe) {
            onDiskWriteFailure(ioe, 0L, meta);
        }
    }

    private void writeOpenStatusMarker(ArchiveMetadata meta) throws IOException {
        String statusJson = codec.encodeArchiveStatus(
            "OPEN",
            meta.archiveType(),
            meta.entityId(),
            meta.parentSessionId(),
            meta.openedAtEpochMillis(),
            null,
            meta.eventCount(),
            meta.gappedEventsCount(),
            "",
            false,
            false,
            "ACTIVE");
        fileSystem.writeBytes(
            meta.directory().resolve(ArchiveRetentionManager.STATUS_FILE_NAME),
            statusJson.getBytes(StandardCharsets.UTF_8));
    }

    private void openTimelineWriter(ArchiveMetadata meta) throws IOException {
        if (meta.timelineWriter() != null) {
            return;
        }
        OutputStream out = fileSystem.openAppend(meta.directory().resolve(TIMELINE_FILE));
        meta.setTimelineWriter(new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8), 8192));
    }

    private void appendLineToArchive(ArchiveMetadata meta, String jsonLine) throws IOException {
        if (meta.timelineWriter() == null) {
            fileSystem.createDirectories(meta.directory());
            writeOpenStatusMarker(meta);
            openTimelineWriter(meta);
        }
        BufferedWriter writer = meta.timelineWriter();
        writer.write(jsonLine);
        writer.write('\n');
        writer.flush();
    }

    private Path resolveUniqueFreshDirectory(Path plannedDirectory) {
        Path normalized = plannedDirectory.toAbsolutePath().normalize();
        if (!fileSystem.exists(normalized) && !incompleteProtectedDirs.contains(normalized)) {
            return normalized;
        }
        Path parent = normalized.getParent();
        String baseName = normalized.getFileName().toString();
        int suffix = 2;
        while (true) {
            Path candidate = parent.resolve(baseName + "_" + suffix);
            if (!fileSystem.exists(candidate) && !incompleteProtectedDirs.contains(candidate)) {
                return candidate;
            }
            suffix++;
        }
    }

    private void runRetentionSafely() {
        if (healthState == DiagnosticsHealthState.WRITE_FAILED) {
            return;
        }
        try {
            Set<Path> protectedDirs = new HashSet<Path>();
            if (activeWorldArchive != null) {
                protectedDirs.add(activeWorldArchive.directory().toAbsolutePath().normalize());
            }
            for (ArchiveMetadata taskMeta : activeTaskArchives.values()) {
                protectedDirs.add(taskMeta.directory().toAbsolutePath().normalize());
            }
            protectedDirs.addAll(incompleteProtectedDirs);
            protectedDirs.addAll(directoryTracker.exportingDirectories());
            retentionManager.enforceRetention(protectedDirs);
        } catch (IOException ioe) {
            onDiskWriteFailure(ioe, 0L, null);
        }
    }

    private void onDiskWriteFailure(IOException ioe, long failedSequence, ArchiveMetadata affectedArchive) {
        if (failedSequence > 0L) {
            faultGapBuffer.recordGap(failedSequence);
        }
        if (affectedArchive != null) {
            affectedArchive.markGap(1L);
            closeWriterQuietly(affectedArchive);
        } else {
            if (activeWorldArchive != null) {
                activeWorldArchive.markGap(1L);
                closeWriterQuietly(activeWorldArchive);
            }
            for (ArchiveMetadata taskMeta : activeTaskArchives.values()) {
                taskMeta.markGap(1L);
                closeWriterQuietly(taskMeta);
            }
        }

        lastWriteFailureEpochMillis = clock.epochMillis();
        String errMsg = ioe.getMessage() == null || ioe.getMessage().trim().isEmpty()
            ? ioe.getClass().getSimpleName()
            : ioe.getMessage().trim();

        DiagnosticsHealthSnapshot alertSnapshot = null;
        queueLock.lock();
        try {
            boolean stateChanged = healthState != DiagnosticsHealthState.WRITE_FAILED;
            healthState = DiagnosticsHealthState.WRITE_FAILED;
            lastErrorSummary = errMsg;
            if (stateChanged) {
                alertSnapshot = snapshotHealthLocked();
            }
        } finally {
            queueLock.unlock();
        }
        if (alertSnapshot != null) {
            notifyHealthListenerSafely(alertSnapshot);
        }
    }

    private void notifyHealthListenerSafely(DiagnosticsHealthSnapshot snapshot) {
        try {
            healthListener.onHealthChanged(snapshot);
        } catch (RuntimeException ignored) {
            // Listener failures must never destabilize or block the diagnostics writer
        }
    }

    private void flushOpenWritersQuietly() {
        flushWriterQuietly(activeWorldArchive);
        for (ArchiveMetadata taskMeta : activeTaskArchives.values()) {
            flushWriterQuietly(taskMeta);
        }
    }

    private void flushWriterQuietly(ArchiveMetadata meta) {
        if (meta != null && meta.timelineWriter() != null) {
            try {
                meta.timelineWriter().flush();
            } catch (IOException ignored) {
                // handled on next write
            }
        }
    }

    private void closeAllWritersQuietly() {
        closeWriterQuietly(activeWorldArchive);
        for (ArchiveMetadata taskMeta : activeTaskArchives.values()) {
            closeWriterQuietly(taskMeta);
        }
    }

    private void closeWriterQuietly(ArchiveMetadata meta) {
        if (meta != null && meta.timelineWriter() != null) {
            try {
                meta.timelineWriter().flush();
            } catch (IOException ignored) {
                // best effort
            }
            try {
                meta.timelineWriter().close();
            } catch (IOException ignored) {
                // best effort
            }
            meta.setTimelineWriter(null);
        }
    }

    private static byte[] gzipUtf8(String text) throws IOException {
        byte[] raw = text.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(256, raw.length / 2));
        try (GZIPOutputStream gzip = new GZIPOutputStream(baos)) {
            gzip.write(raw);
        }
        return baos.toByteArray();
    }

    private static String jsonString(JsonObject obj, String key, String fallback) {
        JsonElement el = obj.get(key);
        return el != null && el.isJsonPrimitive() ? el.getAsString() : fallback;
    }

    private static long jsonLong(JsonObject obj, String key, long fallback) {
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive()) {
            try {
                return el.getAsLong();
            } catch (RuntimeException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    interface DirectoryTracker {

        void updateWorldSessionDirectory(SessionId sessionId, Path resolvedDir);

        void updateTaskDirectory(TaskId taskId, Path resolvedDir);

        Set<Path> exportingDirectories();

        boolean isUnresolvedFault(String entityId);
    }

    abstract static class WriteCommand {

        final boolean countsTowardDataBudget;
        final long estimatedBytes;
        final long gapSequenceNumber;

        WriteCommand(boolean countsTowardDataBudget, long estimatedBytes, long gapSequenceNumber) {
            this.countsTowardDataBudget = countsTowardDataBudget;
            this.estimatedBytes = Math.max(0L, estimatedBytes);
            this.gapSequenceNumber = gapSequenceNumber;
        }
    }

    static final class StartupScanCommand extends WriteCommand {

        StartupScanCommand() {
            super(false, 0L, 0L);
        }
    }

    static final class OpenWorldSessionCommand extends WriteCommand {

        final SessionId sessionId;
        final long epochMillis;
        final Path plannedDirectory;

        OpenWorldSessionCommand(SessionId sessionId, long epochMillis, Path plannedDirectory) {
            super(false, 0L, 0L);
            this.sessionId = sessionId;
            this.epochMillis = epochMillis;
            this.plannedDirectory = plannedDirectory;
        }
    }

    static final class CloseWorldSessionCommand extends WriteCommand {

        final SessionId sessionId;
        final String reason;
        final long epochMillis;

        CloseWorldSessionCommand(SessionId sessionId, String reason, long epochMillis) {
            super(false, 0L, 0L);
            this.sessionId = sessionId;
            this.reason = reason;
            this.epochMillis = epochMillis;
        }
    }

    static final class OpenTaskArchiveCommand extends WriteCommand {

        final TaskId taskId;
        final SessionId sessionId;
        final String pluginId;
        final String title;
        final long epochMillis;
        final Path plannedDirectory;

        OpenTaskArchiveCommand(
            TaskId taskId,
            SessionId sessionId,
            String pluginId,
            String title,
            long epochMillis,
            Path plannedDirectory) {
            super(false, 0L, 0L);
            this.taskId = taskId;
            this.sessionId = sessionId;
            this.pluginId = pluginId;
            this.title = title;
            this.epochMillis = epochMillis;
            this.plannedDirectory = plannedDirectory;
        }
    }

    static final class CloseTaskArchiveCommand extends WriteCommand {

        final TaskId taskId;
        final TaskState terminalState;
        final String rootCauseCode;
        final String summaryText;
        final long epochMillis;

        CloseTaskArchiveCommand(
            TaskId taskId,
            TaskState terminalState,
            String rootCauseCode,
            String summaryText,
            long epochMillis) {
            super(false, 0L, 0L);
            this.taskId = taskId;
            this.terminalState = terminalState;
            this.rootCauseCode = rootCauseCode;
            this.summaryText = summaryText;
            this.epochMillis = epochMillis;
        }
    }

    static final class RecordEventCommand extends WriteCommand {

        final DiagnosticsEvent event;
        final long authoritativeSequence;

        RecordEventCommand(DiagnosticsEvent event, long authoritativeSequence, long estimatedBytes) {
            super(true, estimatedBytes, authoritativeSequence);
            this.event = event;
            this.authoritativeSequence = authoritativeSequence;
        }
    }

    static final class WriteSnapshotCommand extends WriteCommand {

        final FieldSnapshotRequest snapshot;
        final boolean topologyThrottled;
        final String effectiveReusedTopologyId;
        final boolean softBudgetExceeded;
        final boolean effectiveDegradedSampling;

        WriteSnapshotCommand(
            FieldSnapshotRequest snapshot,
            boolean topologyThrottled,
            String effectiveReusedTopologyId,
            boolean softBudgetExceeded,
            boolean effectiveDegradedSampling,
            long estimatedBytes,
            long gapSequenceNumber) {
            super(true, estimatedBytes, gapSequenceNumber);
            this.snapshot = snapshot;
            this.topologyThrottled = topologyThrottled;
            this.effectiveReusedTopologyId = effectiveReusedTopologyId;
            this.softBudgetExceeded = softBudgetExceeded;
            this.effectiveDegradedSampling = effectiveDegradedSampling;
        }
    }

    static final class ProbeRecoveryCommand extends WriteCommand {

        ProbeRecoveryCommand() {
            super(false, 0L, 0L);
        }
    }

    static final class FlushCommand extends WriteCommand {

        final CountDownLatch latch;

        FlushCommand(CountDownLatch latch) {
            super(false, 0L, 0L);
            this.latch = latch;
        }
    }

    static final class ShutdownCommand extends WriteCommand {

        final CountDownLatch doneLatch;

        ShutdownCommand(CountDownLatch doneLatch) {
            super(false, 0L, 0L);
            this.doneLatch = doneLatch;
        }
    }
}
