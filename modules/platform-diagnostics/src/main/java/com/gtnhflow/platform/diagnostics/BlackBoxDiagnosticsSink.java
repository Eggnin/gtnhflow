package com.gtnhflow.platform.diagnostics;

import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.service.SessionLifecycleListener;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Production implementation of {@link DiagnosticsSink} and {@link SessionLifecycleListener}
 * providing the two-tier asynchronous black-box logger ({@code world-sessions/} and {@code sessions/}),
 * primary-cause Chinese {@code summary.md}, 5-second duplicate-rejection topology reuse,
 * 5 ms soft-budget degradation reporting, bounded queue + disk-fault circuit breaker, crash
 * incomplete-archive detection, and strict local-only privacy enforcement.
 *
 * <p>All public methods are non-blocking and perform ZERO synchronous disk IO or compression on
 * the calling thread.
 */
public final class BlackBoxDiagnosticsSink implements DiagnosticsSink, SessionLifecycleListener, AutoCloseable {

    private static final String[] PRIORITY_REASON_TOKENS = {
        "EMERGENCY_STOP",
        "CANCEL",
        "REVOKE",
        "TAKEOVER",
        "SESSION_INVALIDATED",
        "FAULT",
        "UNRESOLVED"
    };

    private final DiagnosticsConfig config;
    private final DiagnosticsClock clock;
    private final ArchivePathSanitizer pathSanitizer;
    private final DateTimeFormatter dirTimestampFormatter;
    private final SnapshotThrottleTracker throttleTracker;
    private final DiagnosticsWriteWorker worker;

    private final AtomicInteger totalReservedEvents = new AtomicInteger(0);
    private final ConcurrentHashMap<ActionId, Integer> activeReservations = new ConcurrentHashMap<ActionId, Integer>();
    private final ConcurrentHashMap<TaskId, Path> taskArchivePaths = new ConcurrentHashMap<TaskId, Path>();
    private final Set<Path> exportingDirs = Collections.newSetFromMap(new ConcurrentHashMap<Path, Boolean>());

    private volatile SessionId activeSessionId;
    private volatile Path activeWorldDirectory;

    public BlackBoxDiagnosticsSink(DiagnosticsConfig config) {
        this(config, new NioDiagnosticsFileSystem(), DiagnosticsClock.systemClock(), DiagnosticsHealthListener.noop());
    }

    public BlackBoxDiagnosticsSink(
        DiagnosticsConfig config,
        DiagnosticsFileSystem fileSystem,
        DiagnosticsClock clock,
        DiagnosticsHealthListener healthListener) {
        this.config = Objects.requireNonNull(config, "config");
        Objects.requireNonNull(fileSystem, "fileSystem");
        this.clock = Objects.requireNonNull(clock, "clock");
        DiagnosticsHealthListener listener = healthListener == null ? DiagnosticsHealthListener.noop() : healthListener;
        this.pathSanitizer = new ArchivePathSanitizer();
        this.dirTimestampFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmssSSS")
            .withZone(config.timestampZone());
        this.throttleTracker = new SnapshotThrottleTracker(config.targetRejectThrottleMs());

        DiagnosticsWriteWorker.DirectoryTracker tracker = new DiagnosticsWriteWorker.DirectoryTracker() {

            @Override
            public void updateWorldSessionDirectory(SessionId sessionId, Path resolvedDir) {
                if (sessionId.equals(activeSessionId)) {
                    activeWorldDirectory = resolvedDir;
                }
            }

            @Override
            public void updateTaskDirectory(TaskId taskId, Path resolvedDir) {
                taskArchivePaths.put(taskId, resolvedDir);
            }

            @Override
            public Set<Path> exportingDirectories() {
                return new HashSet<Path>(exportingDirs);
            }
        };

        this.worker = new DiagnosticsWriteWorker(
            config,
            fileSystem,
            clock,
            listener,
            pathSanitizer,
            tracker);
    }

    @Override
    public void onSessionStarted(SessionId sessionId, DimensionId dimensionId, long epochMillis) {
        openWorldSession(sessionId, dimensionId, epochMillis);
    }

    @Override
    public void onSessionInvalidated(SessionId previousSessionId, String reason, long epochMillis) {
        throttleTracker.invalidateSession(previousSessionId);
        closeWorldSession(previousSessionId, reason, epochMillis);
    }

    @Override
    public void openWorldSession(SessionId sessionId, DimensionId dimensionId, long epochMillis) {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(dimensionId, "dimensionId");
        Path plannedDir = planArchiveDirectory("world-sessions", sessionId.value(), epochMillis);
        this.activeSessionId = sessionId;
        this.activeWorldDirectory = plannedDir;
        worker.enqueueControl(new DiagnosticsWriteWorker.OpenWorldSessionCommand(sessionId, epochMillis, plannedDir));

        Map<String, String> details = new LinkedHashMap<String, String>();
        details.put("dimensionId", Integer.toString(dimensionId.value()));
        details.put("archiveDir", plannedDir.getFileName().toString());
        DiagnosticsEvent opened = DiagnosticsEvent.builder(
            "world-session-open-" + sessionId.value(),
            "platform-diagnostics",
            DiagCategory.TASK_LIFECYCLE,
            DiagSeverity.INFO)
            .epochMillis(epochMillis)
            .monotonicNanos(clock.monotonicNanos())
            .sessionId(sessionId)
            .dimensionId(dimensionId)
            .reasonCode("WORLD_SESSION_OPENED")
            .message("世界会话黑匣子日志已开启")
            .details(details)
            .build();
        recordInternal(opened, true);
    }

    @Override
    public void closeWorldSession(SessionId sessionId, String reason, long epochMillis) {
        Objects.requireNonNull(sessionId, "sessionId");
        throttleTracker.invalidateSession(sessionId);
        String cleanReason = reason == null ? "" : reason;
        DiagnosticsEvent closed = DiagnosticsEvent.builder(
            "world-session-close-" + sessionId.value(),
            "platform-diagnostics",
            DiagCategory.TASK_LIFECYCLE,
            DiagSeverity.INFO)
            .epochMillis(epochMillis)
            .monotonicNanos(clock.monotonicNanos())
            .sessionId(sessionId)
            .reasonCode("WORLD_SESSION_CLOSED")
            .message(cleanReason.isEmpty() ? "世界会话黑匣子日志封存" : "世界会话封存：" + cleanReason)
            .build();
        recordInternal(closed, true);
        if (sessionId.equals(activeSessionId)) {
            activeSessionId = null;
            activeWorldDirectory = null;
        }
        worker.enqueueControl(new DiagnosticsWriteWorker.CloseWorldSessionCommand(sessionId, cleanReason, epochMillis));
    }

    @Override
    public void openTaskArchive(TaskId taskId, SessionId sessionId, String pluginId, String title, long epochMillis) {
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(sessionId, "sessionId");
        String safePlugin = pluginId == null ? "" : pluginId;
        String safeTitle = title == null ? "" : title;
        Path plannedDir = planArchiveDirectory("sessions", taskId.value(), epochMillis);
        taskArchivePaths.put(taskId, plannedDir);

        if (!worker.enqueueControl(new DiagnosticsWriteWorker.OpenTaskArchiveCommand(
            taskId,
            sessionId,
            safePlugin,
            safeTitle,
            epochMillis,
            plannedDir))) {
            taskArchivePaths.remove(taskId, plannedDir);
            return;
        }

        Map<String, String> details = new LinkedHashMap<String, String>();
        details.put("pluginId", safePlugin);
        details.put("title", safeTitle);
        DiagnosticsEvent taskOpened = DiagnosticsEvent.builder(
            "task-open-" + taskId.value(),
            "platform-diagnostics",
            DiagCategory.TASK_LIFECYCLE,
            DiagSeverity.INFO)
            .epochMillis(epochMillis)
            .monotonicNanos(clock.monotonicNanos())
            .sessionId(sessionId)
            .taskId(taskId)
            .reasonCode("TASK_ARCHIVE_OPENED")
            .message("任务诊断归档已开启")
            .details(details)
            .build();
        recordInternal(taskOpened, true);
    }

    @Override
    public void closeTaskArchive(
        TaskId taskId,
        TaskState terminalState,
        String rootCauseCode,
        String summaryText,
        long epochMillis) {
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(terminalState, "terminalState");
        String cleanCode = rootCauseCode == null ? "" : rootCauseCode;
        String cleanSummary = summaryText == null ? "" : summaryText;
        worker.enqueueControl(new DiagnosticsWriteWorker.CloseTaskArchiveCommand(
            taskId,
            terminalState,
            cleanCode,
            cleanSummary,
            epochMillis));
    }

    @Override
    public void record(DiagnosticsEvent event) {
        Objects.requireNonNull(event, "event");
        boolean priority = isPriorityEvent(event);
        recordInternal(event, priority);
    }

    @Override
    public void submitSnapshot(FieldSnapshotRequest snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");

        boolean topologyThrottled = false;
        String effectiveReusedTopologyId = snapshot.reusedTopologySnapshotId().orElse(null);

        if (effectiveReusedTopologyId != null && !effectiveReusedTopologyId.isEmpty()) {
            topologyThrottled = true;
        } else if (snapshot.targetRef().isPresent()) {
            TargetRef target = snapshot.targetRef().get();
            Optional<String> reusable = throttleTracker.findReusableTopologySnapshot(
                target,
                snapshot.triggerReason(),
                snapshot.stamp().capturedAtMonotonicNanos());
            if (reusable.isPresent()) {
                topologyThrottled = true;
                effectiveReusedTopologyId = reusable.get();
            }
        }

        boolean softBudgetExceeded = snapshot.captureDurationNanos() > config.softCaptureBudgetNanos();
        boolean effectiveDegraded = snapshot.degradedSampling() || softBudgetExceeded;
        long estimatedBytes = estimateSnapshotBytes(snapshot, topologyThrottled);

        boolean accepted = worker.enqueueData(
            new DiagnosticsWriteWorker.WriteSnapshotCommand(
                snapshot,
                topologyThrottled,
                effectiveReusedTopologyId,
                softBudgetExceeded,
                effectiveDegraded,
                estimatedBytes),
            false,
            totalReservedEvents.get() + 1);

        if (accepted && !topologyThrottled && snapshot.targetRef().isPresent() && snapshot.topology().isPresent()
            && !snapshot.topology().get().degradedPartial() && !snapshot.metadata().containsKey("deferredPeripheralSlices")
            && "1".equals(snapshot.metadata().getOrDefault("supplementTotalSlices", "1"))) {
            throttleTracker.recordTopologyCapture(
                snapshot.targetRef().get(), snapshot.snapshotId(), snapshot.stamp().capturedAtMonotonicNanos());
        }
        if (accepted && (softBudgetExceeded || effectiveDegraded)) {
            emitSoftBudgetDegradedEvent(snapshot, softBudgetExceeded, effectiveDegraded);
        }
    }

    @Override
    public DiagnosticsHealthSnapshot health() {
        return worker.health();
    }

    @Override
    public boolean reserveBudget(ActionId actionId, int estimatedEvents) {
        Objects.requireNonNull(actionId, "actionId");
        if (estimatedEvents <= 0) {
            throw new IllegalArgumentException("estimatedEvents must be > 0, got " + estimatedEvents);
        }
        DiagnosticsHealthSnapshot currentHealth = worker.health();
        if (!currentHealth.canAcceptNewActions()) {
            return false;
        }
        if (activeReservations.containsKey(actionId)) {
            return false;
        }
        long projected = (long) currentHealth.queuedEvents() + totalReservedEvents.get() + estimatedEvents;
        if (projected > config.highWatermarkEvents()) {
            return false;
        }
        Integer previous = activeReservations.putIfAbsent(actionId, Integer.valueOf(estimatedEvents));
        if (previous != null) {
            return false;
        }
        totalReservedEvents.addAndGet(estimatedEvents);
        return true;
    }

    @Override
    public void releaseUnusedReservation(ActionId actionId) {
        if (actionId == null) {
            return;
        }
        Integer remaining = activeReservations.remove(actionId);
        if (remaining != null && remaining.intValue() > 0) {
            totalReservedEvents.addAndGet(-remaining.intValue());
        }
    }

    @Override
    public Optional<String> activeLogDirectoryPath() {
        Path worldDir = activeWorldDirectory;
        if (worldDir != null) {
            return Optional.of(worldDir.toAbsolutePath().normalize().toString());
        }
        return Optional.of(config.rootDirectory().toAbsolutePath().normalize().toString());
    }

    @Override
    public Optional<String> taskArchiveDirectoryPath(TaskId taskId) {
        Objects.requireNonNull(taskId, "taskId");
        Path dir = taskArchivePaths.get(taskId);
        return dir == null ? Optional.<String>empty() : Optional.of(dir.toAbsolutePath().normalize().toString());
    }

    /**
     * Queries whether a duplicate {@code GATE_REJECT} on {@code targetRef} within the configured
     * throttle window (default 5 s) can skip scanning the 33x33 topology and reuse an existing
     * snapshot reference (specs/platform-diagnostics.md §3.2, D02).
     */
    public Optional<String> reusableTopologySnapshotId(
        TargetRef targetRef,
        String triggerReason,
        long nowMonotonicNanos) {
        return throttleTracker.findReusableTopologySnapshot(targetRef, triggerReason, nowMonotonicNanos);
    }

    /**
     * Protects an archive directory from rolling retention cleanup while a multi-frame export is
     * in progress (specs/platform-diagnostics.md §1, §3.2).
     */
    public void beginArchiveExport(Path archiveDirectory) {
        if (archiveDirectory != null) {
            exportingDirs.add(archiveDirectory.toAbsolutePath().normalize());
        }
    }

    public void endArchiveExport(Path archiveDirectory) {
        if (archiveDirectory != null) {
            exportingDirs.remove(archiveDirectory.toAbsolutePath().normalize());
        }
    }

    /**
     * Marks a task archive as having an unresolved fault so rolling retention never prunes it
     * until resolved (specs/platform-diagnostics.md §1, D03).
     */
    @Override
    public void markTaskUnresolvedFault(TaskId taskId, boolean unresolvedFault) {
        Objects.requireNonNull(taskId, "taskId");
        if (!worker.enqueueControl(new DiagnosticsWriteWorker.TaskProtectionCommand(
            taskId, unresolvedFault, taskArchivePaths.containsKey(taskId)))) {
            throw new IllegalStateException("无法排入任务归档保护通知");
        }
    }

    /**
     * Triggers an asynchronous disk-writability probe after a {@link DiagnosticsHealthState#WRITE_FAILED}
     * circuit trip.
     */
    public void requestRecoveryProbe() {
        worker.enqueueControl(new DiagnosticsWriteWorker.ProbeRecoveryCommand());
    }

    public DiagnosticsConfig config() {
        return config;
    }

    boolean ownsSession(SessionId sessionId) {
        return sessionId.equals(activeSessionId);
    }

    /**
     * Waits for all previously enqueued commands to be processed by the background writer thread.
     * Intended for graceful shutdown and deterministic unit tests — never called on hot main-thread paths.
     */
    public boolean flush(long timeoutMillis) {
        return worker.flush(timeoutMillis);
    }

    @Override
    public void close() {
        worker.shutdown(5_000L);
    }

    private void recordInternal(DiagnosticsEvent event, boolean priority) {
        boolean reserved = event.actionId().isPresent() && activeReservations.containsKey(event.actionId().get());
        if (reserved) {
            consumeReservationIfPresent(event.actionId().get());
        }

        // Unrelated traffic cannot consume outstanding result slots or the last emergency slot.
        boolean critical = event.severity() == DiagSeverity.CRITICAL || event.reasonCode().contains("EMERGENCY_STOP");
        int protectedSlots = totalReservedEvents.get() + (reserved || critical ? 0 : 1);
        long estimatedBytes = estimateEventBytes(event);
        worker.enqueueData(new DiagnosticsWriteWorker.RecordEventCommand(event, estimatedBytes), priority, protectedSlots);
    }

    private boolean isPriorityEvent(DiagnosticsEvent event) {
        if (event.severity() == DiagSeverity.CRITICAL) {
            return true;
        }
        DiagCategory cat = event.category();
        if (cat == DiagCategory.DIAGNOSTICS_HEALTH
            || cat == DiagCategory.TASK_LIFECYCLE
            || cat == DiagCategory.UNCAUGHT_ERROR) {
            return true;
        }
        if (event.actionId().isPresent() && activeReservations.containsKey(event.actionId().get())) {
            return true;
        }
        String upperCode = event.reasonCode().toUpperCase(Locale.ROOT);
        for (int i = 0; i < PRIORITY_REASON_TOKENS.length; i++) {
            if (upperCode.contains(PRIORITY_REASON_TOKENS[i])) {
                return true;
            }
        }
        return false;
    }

    private void consumeReservationIfPresent(ActionId actionId) {
        Integer current = activeReservations.get(actionId);
        if (current == null || current.intValue() <= 0) {
            return;
        }
        int next = current.intValue() - 1;
        if (next <= 0) {
            if (activeReservations.remove(actionId, current)) {
                totalReservedEvents.addAndGet(-current.intValue());
            }
        } else if (activeReservations.replace(actionId, current, Integer.valueOf(next))) {
            totalReservedEvents.decrementAndGet();
        }
    }

    private void emitSoftBudgetDegradedEvent(
        FieldSnapshotRequest snapshot,
        boolean softBudgetExceeded,
        boolean effectiveDegraded) {
        Map<String, String> details = new LinkedHashMap<String, String>();
        details.put("snapshotId", snapshot.snapshotId());
        details.put("captureDurationNanos", Long.toString(snapshot.captureDurationNanos()));
        details.put("captureDurationMs",
            String.format(Locale.ROOT, "%.3f", snapshot.captureDurationNanos() / 1_000_000.0));
        details.put("softBudgetNanos", Long.toString(config.softCaptureBudgetNanos()));
        details.put("softBudgetExceeded", Boolean.toString(softBudgetExceeded));
        details.put("degradedSampling", Boolean.toString(effectiveDegraded));
        if (snapshot.deferredSupplementStartNanos().isPresent()) {
            details.put("deferredSupplementStartNanos", snapshot.deferredSupplementStartNanos().get().toString());
        }
        if (snapshot.deferredSupplementEndNanos().isPresent()) {
            details.put("deferredSupplementEndNanos", snapshot.deferredSupplementEndNanos().get().toString());
        }

        DiagnosticsEvent.Builder builder = DiagnosticsEvent.builder(
            "diag-soft-budget-" + snapshot.snapshotId(),
            "platform-diagnostics",
            DiagCategory.DIAGNOSTICS_HEALTH,
            DiagSeverity.WARN)
            .epochMillis(clock.epochMillis())
            .monotonicNanos(snapshot.stamp().capturedAtMonotonicNanos())
            .clientTick(snapshot.stamp().clientTick())
            .sessionId(snapshot.stamp().sessionId())
            .dimensionId(snapshot.stamp().dimensionId())
            .reasonCode("SNAPSHOT_SOFT_BUDGET_DEGRADED")
            .message("现场快照触发 5 ms 软预算降级采样，核心证据已立即入队")
            .details(details);
        if (snapshot.taskId().isPresent()) {
            builder.taskId(snapshot.taskId().get());
        }
        recordInternal(builder.build(), true);
    }

    private Path planArchiveDirectory(String tierDir, String rawEntityId, long epochMillis) {
        String safeTime = dirTimestampFormatter.format(Instant.ofEpochMilli(epochMillis));
        String safeId = pathSanitizer.sanitizeIdForFilename(rawEntityId, "unknown");
        return config.rootDirectory()
            .resolve(tierDir)
            .resolve(safeTime + "_" + safeId)
            .toAbsolutePath()
            .normalize();
    }

    private static long estimateEventBytes(DiagnosticsEvent event) {
        long size = 256L + event.eventId().length() + event.moduleName().length()
            + event.reasonCode().length() + event.message().length() * 2L;
        for (Map.Entry<String, String> entry : event.details().entrySet()) {
            size += entry.getKey().length() + entry.getValue().length() * 2L + 16L;
        }
        return size;
    }

    private static long estimateSnapshotBytes(FieldSnapshotRequest snapshot, boolean topologyThrottled) {
        long size = 512L + snapshot.snapshotId().length() + snapshot.triggerReason().length() * 2L;
        if (snapshot.playerState().isPresent()) {
            size += 2048L + snapshot.playerState().get().mainInventorySlots().size() * 96L;
        }
        if (snapshot.openWindowState().isPresent()) {
            size += 512L + snapshot.openWindowState().get().windowSlots().size() * 96L;
        }
        size += snapshot.targetTelemetries().size() * 384L;
        size += snapshot.knownInventories().size() * 1024L;
        if (!topologyThrottled && snapshot.topology().isPresent()) {
            SparseTopologySnapshot topo = snapshot.topology().get();
            size += topo.nonAirCells().size() * 48L + topo.unloadedBoundaryCells().size() * 32L;
        }
        return size;
    }
}
