package com.gtnhflow.platform.diagnostics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;

/**
 * Immutable primary-cause attribution result produced for a task archive's {@code summary.md}.
 */
public final class RootCauseAnalysis {

    private final boolean taskSucceeded;
    private final RootCauseBucket bucket;
    private final String rootCauseCode;
    private final String explanation;
    private final DiagnosticsEvent primaryEvent;
    private final List<DiagnosticsEvent> secondaryEvents;

    public RootCauseAnalysis(
        boolean taskSucceeded,
        RootCauseBucket bucket,
        String rootCauseCode,
        String explanation,
        DiagnosticsEvent primaryEvent,
        List<DiagnosticsEvent> secondaryEvents) {
        this.taskSucceeded = taskSucceeded;
        this.bucket = Objects.requireNonNull(bucket, "bucket");
        this.rootCauseCode = rootCauseCode == null ? "" : rootCauseCode;
        this.explanation = explanation == null ? "" : explanation;
        this.primaryEvent = primaryEvent;
        this.secondaryEvents = secondaryEvents == null
            ? Collections.<DiagnosticsEvent>emptyList()
            : Collections.unmodifiableList(new ArrayList<DiagnosticsEvent>(secondaryEvents));
    }

    public boolean taskSucceeded() {
        return taskSucceeded;
    }

    public RootCauseBucket bucket() {
        return bucket;
    }

    public String rootCauseCode() {
        return rootCauseCode;
    }

    public String explanation() {
        return explanation;
    }

    public Optional<DiagnosticsEvent> primaryEvent() {
        return Optional.ofNullable(primaryEvent);
    }

    public List<DiagnosticsEvent> secondaryEvents() {
        return secondaryEvents;
    }
}
