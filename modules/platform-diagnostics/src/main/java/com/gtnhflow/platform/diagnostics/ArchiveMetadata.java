package com.gtnhflow.platform.diagnostics;

import java.io.BufferedWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;

/**
 * Worker-thread-owned runtime state for an active world-session or task archive directory.
 */
final class ArchiveMetadata {

    private final String archiveType;
    private final String entityId;
    private final String parentSessionId;
    private final String pluginId;
    private final String title;
    private final long openedAtEpochMillis;
    private Path directory;
    private BufferedWriter timelineWriter;
    private long eventCount;
    private long gappedEventsCount;
    private boolean hasGaps;
    private final FaultGapBuffer pendingGaps;
    private final WorldObservationReport observations;
    private final List<DiagnosticsEvent> recordedEventsForSummary;
    private final Map<String, Long> authoritativeSequencesByEventId;
    private final List<String> snapshotSummaries;

    ArchiveMetadata(
        String archiveType,
        String entityId,
        String parentSessionId,
        String pluginId,
        String title,
        long openedAtEpochMillis,
        Path directory,
        boolean retainEventsForSummary,
        int faultBufferCapacity) {
        this.archiveType = archiveType;
        this.entityId = entityId;
        this.parentSessionId = parentSessionId == null ? "" : parentSessionId;
        this.pluginId = pluginId == null ? "" : pluginId;
        this.title = title == null ? "" : title;
        this.openedAtEpochMillis = openedAtEpochMillis;
        this.directory = directory;
        this.pendingGaps = new FaultGapBuffer(faultBufferCapacity);
        this.observations = "WORLD_SESSION".equals(archiveType) ? new WorldObservationReport() : null;
        this.recordedEventsForSummary = retainEventsForSummary ? new ArrayList<DiagnosticsEvent>() : null;
        this.authoritativeSequencesByEventId = retainEventsForSummary ? new HashMap<String, Long>() : null;
        this.snapshotSummaries = new ArrayList<String>();
    }

    String archiveType() {
        return archiveType;
    }

    String entityId() {
        return entityId;
    }

    String parentSessionId() {
        return parentSessionId;
    }

    String pluginId() {
        return pluginId;
    }

    String title() {
        return title;
    }

    long openedAtEpochMillis() {
        return openedAtEpochMillis;
    }

    Path directory() {
        return directory;
    }

    void updateDirectory(Path resolvedDirectory) {
        this.directory = resolvedDirectory;
    }

    BufferedWriter timelineWriter() {
        return timelineWriter;
    }

    void setTimelineWriter(BufferedWriter writer) {
        this.timelineWriter = writer;
    }

    void eventWritten() {
        eventCount++;
    }

    long eventCount() {
        return eventCount;
    }

    void markGap(long additionalGaps) {
        markIncomplete();
        gappedEventsCount += additionalGaps;
    }

    void markIncomplete() {
        hasGaps = true;
        if (observations != null) {
            observations.endRound();
        }
    }

    void recordMissingRange(long first, long last) {
        markGap(last - first + 1L);
        pendingGaps.recordRange(first, last);
    }

    FaultGapBuffer pendingGaps() {
        return pendingGaps;
    }

    boolean hasGaps() {
        return hasGaps;
    }

    long gappedEventsCount() {
        return gappedEventsCount;
    }

    void trackEventForSummary(DiagnosticsEvent event, long authoritativeSequence) {
        if (observations != null && event.sessionId().isPresent() && entityId.equals(event.sessionId().get().value())) {
            observations.observe(event);
        }
        if (recordedEventsForSummary != null && recordedEventsForSummary.size() < 2048) {
            recordedEventsForSummary.add(event);
            authoritativeSequencesByEventId.put(event.eventId(), Long.valueOf(authoritativeSequence));
        }
    }

    String renderWorldObservations() {
        return observations.render(hasGaps);
    }

    List<DiagnosticsEvent> recordedEventsForSummary() {
        return recordedEventsForSummary;
    }

    Map<String, Long> authoritativeSequencesByEventId() {
        return authoritativeSequencesByEventId;
    }

    void addSnapshotSummary(String summaryLine) {
        if (snapshotSummaries.size() < 256) {
            snapshotSummaries.add(summaryLine);
        }
    }

    List<String> snapshotSummaries() {
        return snapshotSummaries;
    }
}
