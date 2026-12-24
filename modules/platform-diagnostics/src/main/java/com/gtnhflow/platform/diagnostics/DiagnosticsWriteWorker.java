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
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.atomic.AtomicLong;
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
    private final DiagnosticsJsonCodec codec;
    private final RootCauseAnalyzer rootCauseAnalyzer;
    private final SummaryMarkdownRenderer summaryRenderer;
    private final ArchiveRetentionManager retentionManager;
    private final AtomicLong totalGappedEvents = new AtomicLong();
    private final DirectoryTracker directoryTracker;

    private final ReentrantLock queueLock = new ReentrantLock();
    private final Condition notEmpty = queueLock.newCondition();
    private final ArrayDeque<WriteCommand> queue = new ArrayDeque<WriteCommand>();
    // Admission-side membership only. Unknown/late task IDs always belong to the world.
    private final Set<TaskId> queuedOpenTasks = new HashSet<TaskId>();
    // Bound to the close command at admission. Later releases cannot race finalization.
    private final Set<TaskId> protectedOnClose = new HashSet<>();
    private SessionId queuedSession;
    private boolean probeQueued;
    private int pendingFlushes;
    private int pendingLossBatches;
    private DeferredWorldCommand deferredWorld;
    private int queuedDataItems;
    private long queuedDataBytes;
    private boolean shutdownRequested;

    private volatile DiagnosticsHealthState healthState = DiagnosticsHealthState.HEALTHY;
    private volatile String lastErrorSummary = "";
    private volatile long lastWriteFailureEpochMillis;
    private volatile boolean workerStopped;

    // Worker-thread-only state
    // Allocate sequences in consumption order, including losses and writer-generated notices.
    // A producer can already be in the next world while the writer is still draining this one.
    private long sessionSequence;
    private ArchiveMetadata activeWorldArchive;
    private final Map<TaskId, ArchiveMetadata> activeTaskArchives = new HashMap<TaskId, ArchiveMetadata>();
    private final Map<TaskId, SealedTask> sealedTasks = new HashMap<>();
    private final Map<SealedTask, Boolean> pendingProtectionWrites = new LinkedHashMap<>();
    private final Set<Path> incompleteProtectedDirs = new HashSet<Path>();

    private final Thread workerThread;

    DiagnosticsWriteWorker(
        DiagnosticsConfig config,
        DiagnosticsFileSystem fileSystem,
        DiagnosticsClock clock,
        DiagnosticsHealthListener healthListener,
        ArchivePathSanitizer pathSanitizer,
        DirectoryTracker directoryTracker) {
        this.config = config;
        this.fileSystem = fileSystem;
        this.clock = clock;
        this.healthListener = healthListener;
        this.pathSanitizer = pathSanitizer;
        this.codec = new DiagnosticsJsonCodec();
        this.rootCauseAnalyzer = new RootCauseAnalyzer();
        this.summaryRenderer = new SummaryMarkdownRenderer(config.timestampZone());
        this.retentionManager = new ArchiveRetentionManager(config, fileSystem, codec);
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

    boolean enqueueData(WriteCommand command, boolean priorityTail, int protectedSlots) {
        DiagnosticsHealthSnapshot alertSnapshot = null;
        boolean accepted = false;
        queueLock.lock();
        try {
            if (shutdownRequested || workerStopped) {
                totalGappedEvents.incrementAndGet();
                return false;
            }
            int nextItems = queuedDataItems + 1;
            long nextBytes = queuedDataBytes + command.estimatedBytes;
            boolean full = (long) nextItems + protectedSlots > config.queueCapacityEvents()
                || nextBytes > config.maxQueuedBytes();
            boolean high = nextItems >= config.highWatermarkEvents() || nextBytes >= config.highWatermarkBytes();
            boolean diskUnavailable = healthState == DiagnosticsHealthState.WRITE_FAILED && !recoveryDue();
            if (deferredWorld != null || full || (!priorityTail && (high || diskUnavailable))) {
                dropDataLocked(command.taskId());
            } else {
                queue.addLast(command);
                queuedDataItems = nextItems;
                queuedDataBytes = nextBytes;
                accepted = true;
            }
            if ((high || full) && healthState == DiagnosticsHealthState.HEALTHY) {
                healthState = DiagnosticsHealthState.DEGRADED_HIGH_WATERMARK;
                lastErrorSummary = full ? "Diagnostics queue full" : "Diagnostics queue reached high watermark";
                alertSnapshot = snapshotHealthLocked();
            }
            notEmpty.signal();
        } finally {
            queueLock.unlock();
        }
        if (alertSnapshot != null) {
            notifyHealthListenerSafely(alertSnapshot);
        }
        return accepted;
    }

    private void dropDataLocked(TaskId owner) {
        totalGappedEvents.incrementAndGet();
        if (deferredWorld != null) {
            deferredWorld.missed++;
            return;
        }
        // Each run between accepted commands occupies a single slot without any payload.
        WriteCommand tail = queue.peekLast();
        DroppedDataCommand loss;
        if (tail instanceof DroppedDataCommand) {
            loss = (DroppedDataCommand) tail;
        } else {
            loss = new DroppedDataCommand();
            queue.addLast(loss);
            pendingLossBatches++;
        }
        loss.add(queuedOpenTasks.contains(owner) ? owner : null, config.faultBufferCapacity());
    }

    // Allow room for a loss batch per data command and an independent control budget.
    // Above this bound, only matching closes, bounded barriers and shutdown can add work.
    private boolean controlBacklogFull() {
        return queue.size() >= 2L * config.queueCapacityEvents() + config.faultBufferCapacity();
    }

    private boolean recoveryDue() {
        return clock.epochMillis() - lastWriteFailureEpochMillis >= config.writeRecoveryCooldownMs();
    }

    boolean enqueueControl(WriteCommand command) {
        DiagnosticsHealthSnapshot alert = null;
        queueLock.lock();
        try {
            if (shutdownRequested || workerStopped) {
                return false;
            }
            boolean openWorld = command instanceof OpenWorldSessionCommand;
            boolean openTask = command instanceof OpenTaskArchiveCommand;
            if (command instanceof TaskProtectionCommand) {
                TaskProtectionCommand update = (TaskProtectionCommand) command;
                if (!update.known || queuedOpenTasks.contains(update.taskId)) {
                    if (update.protect) {
                        if (!update.known && protectedOnClose.size() >= config.queueCapacityEvents()) return false;
                        protectedOnClose.add(update.taskId);
                    } else {
                        protectedOnClose.remove(update.taskId);
                    }
                    return true;
                }
                if (controlBacklogFull()) {
                    if (healthState == DiagnosticsHealthState.HEALTHY) {
                        healthState = DiagnosticsHealthState.DEGRADED_HIGH_WATERMARK;
                        lastErrorSummary = "Diagnostics protection backlog full";
                        alert = snapshotHealthLocked();
                    }
                    return false;
                }
            }
            if ((openWorld || openTask) && (deferredWorld != null || controlBacklogFull()
                || (openTask && queuedOpenTasks.size() >= config.queueCapacityEvents()))) {
                if (openWorld) {
                    if (deferredWorld == null) {
                        deferredWorld = new DeferredWorldCommand();
                        queue.addLast(deferredWorld);
                    }
                    deferredWorld.latest = (OpenWorldSessionCommand) command;
                    deferredWorld.missed = 0L;
                    queuedSession = deferredWorld.latest.sessionId;
                    queuedOpenTasks.clear();
                    protectedOnClose.clear();
                } else {
                    dropDataLocked(null); // The synthetic TASK_ARCHIVE_OPENED event is missing.
                }
                if (healthState == DiagnosticsHealthState.HEALTHY) {
                    healthState = DiagnosticsHealthState.DEGRADED_HIGH_WATERMARK;
                    lastErrorSummary = "Diagnostics archive control backlog full";
                    alert = snapshotHealthLocked();
                }
                notEmpty.signal();
                return openWorld;
            }
            if (command instanceof OpenTaskArchiveCommand) {
                queuedOpenTasks.add(((OpenTaskArchiveCommand) command).taskId);
            } else if (command instanceof CloseTaskArchiveCommand) {
                CloseTaskArchiveCommand close = (CloseTaskArchiveCommand) command;
                if (!queuedOpenTasks.remove(close.taskId)) {
                    return false;
                }
                close.unresolvedFault = protectedOnClose.remove(close.taskId);
            } else if (command instanceof OpenWorldSessionCommand) {
                if (queuedSession != null) protectedOnClose.clear();
                queuedSession = ((OpenWorldSessionCommand) command).sessionId;
                queuedOpenTasks.clear();
            } else if (command instanceof CloseWorldSessionCommand) {
                if (!((CloseWorldSessionCommand) command).sessionId.equals(queuedSession)) {
                    return false;
                }
                queuedSession = null;
                queuedOpenTasks.clear();
                protectedOnClose.clear();
                if (deferredWorld != null) {
                    deferredWorld.latest = null;
                    return false;
                }
            } else if (command instanceof ProbeRecoveryCommand) {
                if (probeQueued) {
                    return false;
                }
                probeQueued = true;
            } else if (command instanceof FlushCommand) {
                if (pendingFlushes >= config.faultBufferCapacity()) {
                    return false;
                }
                pendingFlushes++;
            }
            queue.addLast(command);
            notEmpty.signal();
            return true;
        } finally {
            queueLock.unlock();
            if (alert != null) {
                notifyHealthListenerSafely(alert);
            }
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

    boolean flush(long timeoutMillis) {
        if (workerStopped) {
            return true;
        }
        CountDownLatch latch = new CountDownLatch(1);
        if (!enqueueControl(new FlushCommand(latch))) {
            return workerStopped;
        }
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
            shutdownRequested || workerStopped ? DiagnosticsHealthState.WRITE_FAILED : healthState,
            queuedDataItems,
            config.queueCapacityEvents(),
            totalGappedEvents.get(),
            shutdownRequested || workerStopped ? "Diagnostics writer closed" : lastErrorSummary);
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
                recoverLowWatermark();
            }
        } finally {
            workerStopped = true;
        }
    }

    private WriteCommand pollNextCommand() {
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
            if (cmd instanceof ProbeRecoveryCommand) {
                probeQueued = false;
            } else if (cmd instanceof FlushCommand) {
                pendingFlushes--;
            } else if (cmd instanceof DeferredWorldCommand) {
                deferredWorld = null;
            } else if (cmd instanceof DroppedDataCommand) {
                pendingLossBatches--;
            }
            if (cmd != null && cmd.countsTowardDataBudget) {
                queuedDataItems = Math.max(0, queuedDataItems - 1);
                queuedDataBytes = Math.max(0L, queuedDataBytes - cmd.estimatedBytes);
            }
        } finally {
            queueLock.unlock();
        }
        return cmd;
    }

    private void recoverLowWatermark() {
        if (healthState != DiagnosticsHealthState.DEGRADED_HIGH_WATERMARK) {
            return;
        }
        DiagnosticsHealthSnapshot recovered = null;
        queueLock.lock();
        try {
            if (pendingLossBatches == 0 && deferredWorld == null && !controlBacklogFull()
                && queuedDataItems <= config.lowWatermarkEvents()
                && queuedDataBytes <= config.highWatermarkBytes() / 2L) {
                healthState = DiagnosticsHealthState.HEALTHY;
                lastErrorSummary = "";
                recovered = snapshotHealthLocked();
            }
        } finally {
            queueLock.unlock();
        }
        if (recovered != null) {
            notifyHealthListenerSafely(recovered);
        }
    }

    private void executeCommandSafely(WriteCommand cmd) {
        try {
            if (cmd.countsTowardDataBudget) {
                // A successful probe may itself append notices before this record.
                if (healthState == DiagnosticsHealthState.WRITE_FAILED && recoveryDue()) {
                    attemptRecovery();
                }
                cmd.gapSequenceNumber = ++sessionSequence;
            }
            if (cmd instanceof DroppedDataCommand) {
                handleDroppedData((DroppedDataCommand) cmd);
                writePendingGapRecoveryIfNeeded();
            } else if (cmd instanceof DeferredWorldCommand) {
                handleDeferredWorld((DeferredWorldCommand) cmd);
            } else if (cmd instanceof StartupScanCommand) {
                handleStartupScan();
            } else if (cmd instanceof OpenWorldSessionCommand) {
                handleOpenWorldSession((OpenWorldSessionCommand) cmd);
            } else if (cmd instanceof CloseWorldSessionCommand) {
                handleCloseWorldSession((CloseWorldSessionCommand) cmd);
            } else if (cmd instanceof OpenTaskArchiveCommand) {
                handleOpenTaskArchive((OpenTaskArchiveCommand) cmd);
            } else if (cmd instanceof CloseTaskArchiveCommand) {
                handleCloseTaskArchive((CloseTaskArchiveCommand) cmd);
            } else if (cmd instanceof TaskProtectionCommand) {
                handleTaskProtection((TaskProtectionCommand) cmd);
            } else if (cmd instanceof RecordEventCommand) {
                handleRecordEvent((RecordEventCommand) cmd);
            } else if (cmd instanceof WriteSnapshotCommand) {
                handleWriteSnapshot((WriteSnapshotCommand) cmd);
            } else if (cmd instanceof ProbeRecoveryCommand) {
                handleProbeRecovery();
            } else if (cmd instanceof FlushCommand) {
                writePendingGapRecoveryIfNeeded();
                flushOpenWriters();
            }
        } catch (IOException ioe) {
            onDiskWriteFailure(ioe, cmd.gapSequenceNumber, activeTaskArchives.get(cmd.taskId()));
        } catch (RuntimeException re) {
            onDiskWriteFailure(new IOException("Unexpected diagnostics writer error: " + re.getMessage(), re),
                cmd.gapSequenceNumber, activeTaskArchives.get(cmd.taskId()));
        } finally {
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

    private void handleDeferredWorld(DeferredWorldCommand deferred) throws IOException {
        if (activeWorldArchive != null) {
            handleCloseWorldSession(new CloseWorldSessionCommand(null, "REPLACED_BY_NEW_SESSION", clock.epochMillis()));
        }
        if (deferred.latest != null) {
            handleOpenWorldSession(deferred.latest);
            if (deferred.missed > 0L) {
                activeWorldArchive.recordMissingRange(1L, deferred.missed);
                sessionSequence = deferred.missed;
                writePendingGapRecoveryIfNeeded();
            }
        }
    }

    private void handleOpenWorldSession(OpenWorldSessionCommand cmd) throws IOException {
        if (activeWorldArchive != null) {
            writePendingGapRecoveryIfNeeded();
            markUnfinishedTasks(cmd.epochMillis);
            finalizeArchive(activeWorldArchive, "REPLACED_BY_NEW_SESSION", cmd.epochMillis, null, null, null);
            activeWorldArchive = null;
        }
        sessionSequence = 0L;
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
            false,
            config.faultBufferCapacity());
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
        markUnfinishedTasks(cmd.epochMillis);
        ArchiveMetadata closing = activeWorldArchive;
        activeWorldArchive = null;
        finalizeArchive(closing, cmd.reason, cmd.epochMillis, null, null, null);
        runRetentionSafely();
    }

    private void handleOpenTaskArchive(OpenTaskArchiveCommand cmd) throws IOException {
        Path resolvedDir = resolveUniqueFreshDirectory(cmd.plannedDirectory);
        directoryTracker.updateTaskDirectory(cmd.taskId, resolvedDir);
        sealedTasks.remove(cmd.taskId);

        ArchiveMetadata meta = new ArchiveMetadata(
            "TASK_ARCHIVE",
            cmd.taskId.value(),
            cmd.sessionId.value(),
            cmd.pluginId,
            cmd.title,
            cmd.epochMillis,
            resolvedDir,
            true,
            config.faultBufferCapacity());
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
        if (meta == null) {
            return;
        }
        sealedTasks.put(cmd.taskId, new SealedTask(meta, cmd.epochMillis, cmd.terminalState));
        finalizeArchive(meta, cmd.rootCauseCode, cmd.epochMillis, cmd.terminalState, cmd.rootCauseCode,
            cmd.summaryText, cmd.unresolvedFault);
        runRetentionSafely();
    }

    private void handleTaskProtection(TaskProtectionCommand cmd) throws IOException {
        SealedTask task = sealedTasks.get(cmd.taskId);
        if (task == null || task.keepForGaps) return;
        pendingProtectionWrites.put(task, cmd.protect);
        if (healthState != DiagnosticsHealthState.WRITE_FAILED) {
            writePendingProtections();
            if (!cmd.protect) runRetentionSafely();
        }
    }

    private void writePendingProtections() throws IOException {
        Iterator<Map.Entry<SealedTask, Boolean>> it = pendingProtectionWrites.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<SealedTask, Boolean> entry = it.next();
            SealedTask task = entry.getKey();
            Path status = task.directory.resolve(ArchiveRetentionManager.STATUS_FILE_NAME);
            if (fileSystem.exists(status)) {
                JsonObject marker = codec.parseJsonObjectOrNull(
                    new String(fileSystem.readBytes(status), StandardCharsets.UTF_8));
                if (task.matches(marker)) {
                    if (marker.get("unresolvedFault").getAsBoolean() != entry.getValue()) {
                        fileSystem.writeBytes(status, codec.withArchiveProtection(marker, entry.getValue()));
                    }
                } else {
                    // A replaced or incomplete marker is never authority to alter or prune an archive.
                    incompleteProtectedDirs.add(task.directory);
                }
            }
            it.remove();
        }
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
            } else if (sealedTasks.containsKey(taskId)) {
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

        if (!ensureWritableOrRecordGap(cmd.gapSequenceNumber, target)) {
            return;
        }

        long archiveSeq = target.eventCount() + 1L;
        String jsonLine = codec.encodeEventLine(
            event,
            cmd.gapSequenceNumber,
            archiveSeq,
            lateReceiptForSealedTask);

        try {
            appendLineToArchive(target, jsonLine);
            target.trackEventForSummary(event, cmd.gapSequenceNumber);
        } catch (IOException ioe) {
            onDiskWriteFailure(ioe, cmd.gapSequenceNumber, target);
        }
    }

    private void handleWriteSnapshot(WriteSnapshotCommand cmd) throws IOException {
        FieldSnapshotRequest snapshot = cmd.snapshot;
        ArchiveMetadata target = null;
        if (snapshot.taskId().isPresent()) {
            target = activeTaskArchives.get(snapshot.taskId().get());
        }
        String session = snapshot.stamp().sessionId().value();
        if (target != null && !session.equals(target.parentSessionId())) {
            recordWriteLoss(cmd.gapSequenceNumber, null);
            return;
        }
        if (target == null) {
            target = activeWorldArchive;
            if (target == null || !session.equals(target.entityId())) {
                // Never let a late supplement carry a previous world's field into this one.
                recordWriteLoss(cmd.gapSequenceNumber, null);
                return;
            }
        }

        if (!ensureWritableOrRecordGap(cmd.gapSequenceNumber, target)) {
            return;
        }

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
            if (cmd.softBudgetExceeded) summary.append("，超过采样软预算");
            if (snapshot.metadata().containsKey("deferredPeripheralSlices")) {
                summary.append("，外围待补采 ").append(snapshot.metadata().get("deferredPeripheralSlices"))
                    .append(" 片，封存后按原快照号在本次世界记录中查找");
            }
            if (snapshot.metadata().containsKey("pendingPrimarySnapshotId")) {
                summary.append("，待补采，关联原快照 ").append(snapshot.metadata().get("pendingPrimarySnapshotId"));
            }
            if ("UNAVAILABLE".equals(snapshot.metadata().get("topologyState"))) summary.append("，未取得外围拓扑");
            if (cmd.topologyThrottled && cmd.effectiveReusedTopologyId != null && !cmd.effectiveReusedTopologyId.isEmpty()) {
                summary.append("，复用拓扑 `").append(cmd.effectiveReusedTopologyId).append("`");
            }
            summary.append("）");
            target.addSnapshotSummary(summary.toString());
        } catch (IOException ioe) {
            onDiskWriteFailure(ioe, cmd.gapSequenceNumber, target);
        }
    }

    private void handleDroppedData(DroppedDataCommand cmd) {
        long offset = sessionSequence;
        sessionSequence += cmd.count;
        if (activeWorldArchive != null) {
            activeWorldArchive.recordMissingRange(offset + 1L, sessionSequence);
        }
        for (Map.Entry<TaskId, FaultGapBuffer> entry : cmd.byTask.entrySet()) {
            ArchiveMetadata task = activeTaskArchives.get(entry.getKey());
            if (task != null) {
                FaultGapBuffer missing = entry.getValue();
                task.markGap(missing.count());
                missing.appendTo(task.pendingGaps(), offset);
            }
        }
    }

    private void handleProbeRecovery() {
        if (healthState == DiagnosticsHealthState.WRITE_FAILED) {
            attemptRecovery();
        }
    }

    private void handleShutdown(ShutdownCommand cmd) {
        try {
            writePendingGapRecoveryIfNeeded();
            long now = clock.epochMillis();
            markUnfinishedTasks(now);
            if (activeWorldArchive != null) {
                finalizeArchive(activeWorldArchive, "PROCESS_SHUTDOWN", now, null, null, null);
            }
        } finally {
            closeAllWritersQuietly();
            cmd.doneLatch.countDown();
        }
    }

    // The process may exit before a normal disconnect. An unfinished task has no known outcome.
    private void markUnfinishedTasks(long now) {
        for (ArchiveMetadata task : activeTaskArchives.values()) {
            if (healthState == DiagnosticsHealthState.WRITE_FAILED) {
                closeWriterQuietly(task);
                continue; // Keep OPEN for the next startup scan.
            }
            try {
                closeWriter(task);
                String status = codec.encodeArchiveStatus(
                    "INCOMPLETE", task.archiveType(), task.entityId(), task.parentSessionId(),
                    task.openedAtEpochMillis(), Long.valueOf(now), task.eventCount(), task.gappedEventsCount(),
                    "", true, true, "SESSION_ENDED_WITH_ACTIVE_TASK");
                fileSystem.writeBytes(task.directory().resolve(SUMMARY_FILE),
                    summaryRenderer.renderInterruptedBanner(task.entityId(), now).getBytes(StandardCharsets.UTF_8));
                fileSystem.writeBytes(task.directory().resolve(ArchiveRetentionManager.STATUS_FILE_NAME),
                    status.getBytes(StandardCharsets.UTF_8));
            } catch (IOException ioe) {
                onDiskWriteFailure(ioe, 0L, task);
            }
        }
        activeTaskArchives.clear();
    }

    private boolean ensureWritableOrRecordGap(long sequenceNumber, ArchiveMetadata affectedArchive) {
        if (healthState != DiagnosticsHealthState.WRITE_FAILED) {
            return true;
        }
        if (sequenceNumber == 0L && recoveryDue() && attemptRecovery()) {
            return true;
        }
        recordWriteLoss(sequenceNumber, affectedArchive);
        return false;
    }

    private void recordWriteLoss(long sequence, ArchiveMetadata archive) {
        if (sequence > 0L) {
            totalGappedEvents.incrementAndGet();
            if (activeWorldArchive != null) {
                activeWorldArchive.recordMissingRange(sequence, sequence);
            }
            if (archive != null && archive != activeWorldArchive) {
                archive.recordMissingRange(sequence, sequence);
            }
        } else if (archive != null) {
            archive.markIncomplete();
        }
    }

    private boolean attemptRecovery() {
        ArchiveMetadata probe = activeWorldArchive;
        if (probe == null && !activeTaskArchives.isEmpty()) {
            probe = activeTaskArchives.values().iterator().next();
        }
        if (probe == null && pendingProtectionWrites.isEmpty()) {
            // A directory that already exists is not evidence that a timeline can be written.
            return false;
        }
        try {
            if (probe != null) {
                fileSystem.createDirectories(probe.directory().resolve(SNAPSHOTS_DIR));
                writeOpenStatusMarker(probe);
                openTimelineWriter(probe);
            }
            writePendingProtections();
        } catch (IOException ioe) {
            onDiskWriteFailure(ioe, 0L, probe);
            return false;
        }

        // Keep G02/G07 closed for the entire probe, including the actual timeline writes.
        if (!writeGapRecoveryNotices(lastErrorSummary)) {
            return false;
        }
        DiagnosticsHealthSnapshot recoveredSnapshot;
        queueLock.lock();
        try {
            if (pendingLossBatches != 0 || deferredWorld != null || controlBacklogFull()
                || queuedDataItems >= config.highWatermarkEvents() || queuedDataBytes >= config.highWatermarkBytes()) {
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
        notifyHealthListenerSafely(recoveredSnapshot);
        return true;
    }

    private void writePendingGapRecoveryIfNeeded() {
        if (healthState != DiagnosticsHealthState.WRITE_FAILED) {
            writeGapRecoveryNotices(lastErrorSummary);
        }
    }

    private boolean writeGapRecoveryNotices(String previousError) {
        if (activeWorldArchive != null && !writeGapRecoveryNotice(activeWorldArchive, previousError)) {
            return false;
        }
        for (ArchiveMetadata task : activeTaskArchives.values()) {
            if (!writeGapRecoveryNotice(task, previousError)) {
                return false;
            }
        }
        return true;
    }

    private boolean writeGapRecoveryNotice(ArchiveMetadata archive, String previousError) {
        FaultGapBuffer gaps = archive.pendingGaps();
        if (!gaps.hasPendingIntervals()) {
            return true;
        }
        Map<String, String> details = new LinkedHashMap<String, String>();
        details.put("gapIntervals", gaps.formatIntervals());
        details.put("gapIntervalsEstimated", Boolean.toString(gaps.overflowedMerges() > 0L));
        details.put("cumulativeGappedEvents", Long.toString(archive.gappedEventsCount()));
        details.put("overflowedIntervalMerges", Long.toString(gaps.overflowedMerges()));
        details.put("autoResumeOldTasks", "false");
        if (previousError != null && !previousError.isEmpty()) {
            details.put("previousError", previousError);
        }
        boolean task = !archive.parentSessionId().isEmpty();
        String sessionId = task ? archive.parentSessionId() : archive.entityId();
        long seq = sessionSequence + 1L;
        DiagnosticsEvent.Builder event = DiagnosticsEvent.builder(
            "diag-gap-recovery-" + sessionId + "-" + seq,
            "platform-diagnostics", DiagCategory.DIAGNOSTICS_HEALTH, DiagSeverity.WARN)
            .epochMillis(clock.epochMillis())
            .monotonicNanos(clock.monotonicNanos())
            .sessionId(new SessionId(sessionId))
            .reasonCode("DIAGNOSTICS_GAP_RECONCILED")
            .message(gaps.overflowedMerges() > 0L
                ? "黑匣子已补记缺口，缓冲区满，合并区间为估算范围，不自动续跑旧任务"
                : "黑匣子记录恢复，已补记缺失序号区间，不自动续跑旧任务")
            .details(details);
        if (task) {
            event.taskId(new TaskId(archive.entityId()));
        }
        try {
            String line = codec.encodeEventLine(event.build(), seq, archive.eventCount() + 1L, false);
            appendLineToArchive(archive, line);
            sessionSequence = seq;
            gaps.acknowledge();
            return true;
        } catch (IOException ioe) {
            onDiskWriteFailure(ioe, 0L, archive);
            return false;
        }
    }

    private void finalizeArchive(
        ArchiveMetadata meta,
        String reason,
        long closedAtEpochMillis,
        TaskState terminalState,
        String rootCauseCode,
        String summaryText) {
        finalizeArchive(meta, reason, closedAtEpochMillis, terminalState, rootCauseCode, summaryText, false);
    }

    private void finalizeArchive(
        ArchiveMetadata meta,
        String reason,
        long closedAtEpochMillis,
        TaskState terminalState,
        String rootCauseCode,
        String summaryText,
        boolean taskProtected) {
        if (healthState == DiagnosticsHealthState.WRITE_FAILED) {
            closeWriterQuietly(meta);
            return;
        }
        try {
            closeWriter(meta);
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
            } else if ("WORLD_SESSION".equals(meta.archiveType())) {
                fileSystem.writeBytes(meta.directory().resolve("observation.md"),
                    meta.renderWorldObservations().getBytes(StandardCharsets.UTF_8));
            }

            boolean unresolvedFault = taskProtected || (terminalState == TaskState.FAILED && hasGaps);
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
        meta.eventWritten();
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
        recordWriteLoss(failedSequence, affectedArchive);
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
        // Gate checks must see the failure even if closing the failed stream stalls.
        if (affectedArchive != null) {
            closeWriterQuietly(affectedArchive);
        } else {
            closeAllWritersQuietly();
        }
    }

    private void notifyHealthListenerSafely(DiagnosticsHealthSnapshot snapshot) {
        try {
            healthListener.onHealthChanged(snapshot);
        } catch (RuntimeException ignored) {
            // Listener failures must never destabilize or block the diagnostics writer
        }
    }

    private void flushOpenWriters() {
        flushWriter(activeWorldArchive);
        for (ArchiveMetadata task : activeTaskArchives.values()) {
            flushWriter(task);
        }
    }

    private void flushWriter(ArchiveMetadata meta) {
        if (meta != null && meta.timelineWriter() != null) {
            try {
                meta.timelineWriter().flush();
            } catch (IOException ioe) {
                onDiskWriteFailure(ioe, 0L, meta);
            }
        }
    }

    private void closeWriter(ArchiveMetadata meta) throws IOException {
        BufferedWriter writer = meta.timelineWriter();
        if (writer != null) {
            meta.setTimelineWriter(null);
            writer.close();
        }
    }

    private void closeAllWritersQuietly() {
        closeWriterQuietly(activeWorldArchive);
        for (ArchiveMetadata taskMeta : activeTaskArchives.values()) {
            closeWriterQuietly(taskMeta);
        }
    }

    private void closeWriterQuietly(ArchiveMetadata meta) {
        if (meta != null) {
            try {
                closeWriter(meta);
            } catch (IOException ignored) {
                // Only for cleanup after a reported writer failure; leave the OPEN marker intact.
            }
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
    }

    // Keep only the exact marker identity. Never retain the task timeline or infer a path from an ID.
    private static final class SealedTask {
        final Path directory;
        final String id;
        final String session;
        final long opened;
        final long closed;
        final boolean keepForGaps;

        SealedTask(ArchiveMetadata meta, long closed, TaskState terminal) {
            this.directory = meta.directory();
            this.id = meta.entityId();
            this.session = meta.parentSessionId();
            this.opened = meta.openedAtEpochMillis();
            this.closed = closed;
            this.keepForGaps = terminal == TaskState.FAILED && meta.hasGaps();
        }

        boolean matches(JsonObject marker) {
            if (marker == null || !marker.has("unresolvedFault") || !marker.get("unresolvedFault").isJsonPrimitive()
                || !marker.getAsJsonPrimitive("unresolvedFault").isBoolean()) return false;
            String status = jsonString(marker, "status", "");
            return ("COMPLETE".equals(status) || "COMPLETE_WITH_GAPS".equals(status))
                && "TASK_ARCHIVE".equals(jsonString(marker, "archiveType", ""))
                && id.equals(jsonString(marker, "entityId", ""))
                && session.equals(jsonString(marker, "parentSessionId", ""))
                && opened == jsonLong(marker, "openedAtEpochMillis", ~opened)
                && closed == jsonLong(marker, "closedAtEpochMillis", ~closed);
        }
    }

    abstract static class WriteCommand {

        final boolean countsTowardDataBudget;
        final long estimatedBytes;
        long gapSequenceNumber;

        TaskId taskId() {
            return null;
        }

        WriteCommand(boolean countsTowardDataBudget, long estimatedBytes) {
            this.countsTowardDataBudget = countsTowardDataBudget;
            this.estimatedBytes = Math.max(0L, estimatedBytes);
        }
    }

    static final class StartupScanCommand extends WriteCommand {

        StartupScanCommand() {
            super(false, 0L);
        }
    }

    // During extreme lifecycle churn retain one pending world, never append its data to
    // the previous world. The queue lock hands off the latest identity and its own losses.
    private static final class DeferredWorldCommand extends WriteCommand {
        private OpenWorldSessionCommand latest;
        private long missed;

        DeferredWorldCommand() {
            super(false, 0L);
        }
    }

    static final class OpenWorldSessionCommand extends WriteCommand {

        final SessionId sessionId;
        final long epochMillis;
        final Path plannedDirectory;

        OpenWorldSessionCommand(SessionId sessionId, long epochMillis, Path plannedDirectory) {
            super(false, 0L);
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
            super(false, 0L);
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
            super(false, 0L);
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
        boolean unresolvedFault;

        CloseTaskArchiveCommand(
            TaskId taskId,
            TaskState terminalState,
            String rootCauseCode,
            String summaryText,
            long epochMillis) {
            super(false, 0L);
            this.taskId = taskId;
            this.terminalState = terminalState;
            this.rootCauseCode = rootCauseCode;
            this.summaryText = summaryText;
            this.epochMillis = epochMillis;
        }
    }

    static final class TaskProtectionCommand extends WriteCommand {
        final TaskId taskId;
        final boolean protect;
        final boolean known;

        TaskProtectionCommand(TaskId taskId, boolean protect, boolean known) {
            super(false, 0L);
            this.taskId = taskId;
            this.protect = protect;
            this.known = known;
        }
    }

    static final class RecordEventCommand extends WriteCommand {

        final DiagnosticsEvent event;

        RecordEventCommand(DiagnosticsEvent event, long estimatedBytes) {
            super(true, estimatedBytes);
            this.event = event;
        }

        @Override
        TaskId taskId() {
            return event.taskId().orElse(null);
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
            long estimatedBytes) {
            super(true, estimatedBytes);
            this.snapshot = snapshot;
            this.topologyThrottled = topologyThrottled;
            this.effectiveReusedTopologyId = effectiveReusedTopologyId;
            this.softBudgetExceeded = softBudgetExceeded;
            this.effectiveDegradedSampling = effectiveDegradedSampling;
        }

        @Override
        TaskId taskId() {
            return snapshot.taskId().orElse(null);
        }
    }

    // Adjacent losses occupy one FIFO slot. Only currently open tasks can allocate an interval
    // buffer. Within the batch, offsets are relative to the writer's sequence at dequeue time.
    private static final class DroppedDataCommand extends WriteCommand {

        private long count;
        private final Map<TaskId, FaultGapBuffer> byTask = new HashMap<TaskId, FaultGapBuffer>();

        DroppedDataCommand() {
            super(false, 0L);
        }

        void add(TaskId owner, int capacity) {
            count++;
            if (owner != null) {
                byTask.computeIfAbsent(owner, id -> new FaultGapBuffer(capacity)).recordRange(count, count);
            }
        }
    }

    static final class ProbeRecoveryCommand extends WriteCommand {

        ProbeRecoveryCommand() {
            super(false, 0L);
        }
    }

    static final class FlushCommand extends WriteCommand {

        final CountDownLatch latch;

        FlushCommand(CountDownLatch latch) {
            super(false, 0L);
            this.latch = latch;
        }
    }

    static final class ShutdownCommand extends WriteCommand {

        final CountDownLatch doneLatch;

        ShutdownCommand(CountDownLatch doneLatch) {
            super(false, 0L);
            this.doneLatch = doneLatch;
        }
    }
}
