package com.gtnhflow.api.publicapi.diagnostics;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;

/**
 * Deeply immutable diagnostic event submitted from the client main thread to the asynchronous
 * black-box writer (specs/platform-diagnostics.md §2).
 */
public final class DiagnosticsEvent {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    private final int schemaVersion;
    private final String eventId;
    private final long sequenceNumber;
    private final long epochMillis;
    private final long monotonicNanos;
    private final long clientTick;
    private final String moduleName;
    private final DiagCategory category;
    private final DiagSeverity severity;
    private final String reasonCode;
    private final String message;
    private final SessionId sessionId;
    private final DimensionId dimensionId;
    private final TaskId taskId;
    private final TaskGeneration taskGeneration;
    private final StepId stepId;
    private final ActionId actionId;
    private final String correlatedEventId;
    private final Map<String, String> details;

    private DiagnosticsEvent(Builder builder) {
        if (builder.schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be >= 1");
        }
        if (builder.sequenceNumber < 0L) {
            throw new IllegalArgumentException("sequenceNumber must be >= 0");
        }
        if (builder.clientTick < 0L) {
            throw new IllegalArgumentException("clientTick must be >= 0");
        }
        this.schemaVersion = builder.schemaVersion;
        this.eventId = requireNonBlank(builder.eventId, "eventId");
        this.sequenceNumber = builder.sequenceNumber;
        this.epochMillis = builder.epochMillis;
        this.monotonicNanos = builder.monotonicNanos;
        this.clientTick = builder.clientTick;
        this.moduleName = requireNonBlank(builder.moduleName, "moduleName");
        this.category = Objects.requireNonNull(builder.category, "category");
        this.severity = Objects.requireNonNull(builder.severity, "severity");
        this.reasonCode = builder.reasonCode == null ? "" : builder.reasonCode;
        this.message = builder.message == null ? "" : builder.message;
        this.sessionId = builder.sessionId;
        this.dimensionId = builder.dimensionId;
        this.taskId = builder.taskId;
        this.taskGeneration = builder.taskGeneration;
        this.stepId = builder.stepId;
        this.actionId = builder.actionId;
        this.correlatedEventId = builder.correlatedEventId;
        this.details = copyDetails(builder.details);
    }

    public static Builder builder(String eventId, String moduleName, DiagCategory category, DiagSeverity severity) {
        return new Builder(eventId, moduleName, category, severity);
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    public String eventId() {
        return eventId;
    }

    public long sequenceNumber() {
        return sequenceNumber;
    }

    public long epochMillis() {
        return epochMillis;
    }

    public long monotonicNanos() {
        return monotonicNanos;
    }

    public long clientTick() {
        return clientTick;
    }

    public String moduleName() {
        return moduleName;
    }

    public DiagCategory category() {
        return category;
    }

    public DiagSeverity severity() {
        return severity;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public String message() {
        return message;
    }

    public Optional<SessionId> sessionId() {
        return Optional.ofNullable(sessionId);
    }

    public Optional<DimensionId> dimensionId() {
        return Optional.ofNullable(dimensionId);
    }

    public Optional<TaskId> taskId() {
        return Optional.ofNullable(taskId);
    }

    public Optional<TaskGeneration> taskGeneration() {
        return Optional.ofNullable(taskGeneration);
    }

    public Optional<StepId> stepId() {
        return Optional.ofNullable(stepId);
    }

    public Optional<ActionId> actionId() {
        return Optional.ofNullable(actionId);
    }

    public Optional<String> correlatedEventId() {
        return Optional.ofNullable(correlatedEventId);
    }

    public Map<String, String> details() {
        return details;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    private static Map<String, String> copyDetails(Map<String, String> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> copy = new LinkedHashMap<String, String>(input.size());
        for (Map.Entry<String, String> entry : input.entrySet()) {
            copy.put(
                Objects.requireNonNull(entry.getKey(), "details key"),
                Objects.requireNonNull(entry.getValue(), "details value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DiagnosticsEvent)) {
            return false;
        }
        DiagnosticsEvent other = (DiagnosticsEvent) o;
        return schemaVersion == other.schemaVersion
            && sequenceNumber == other.sequenceNumber
            && epochMillis == other.epochMillis
            && monotonicNanos == other.monotonicNanos
            && clientTick == other.clientTick
            && eventId.equals(other.eventId)
            && moduleName.equals(other.moduleName)
            && category == other.category
            && severity == other.severity
            && reasonCode.equals(other.reasonCode)
            && message.equals(other.message)
            && Objects.equals(sessionId, other.sessionId)
            && Objects.equals(dimensionId, other.dimensionId)
            && Objects.equals(taskId, other.taskId)
            && Objects.equals(taskGeneration, other.taskGeneration)
            && Objects.equals(stepId, other.stepId)
            && Objects.equals(actionId, other.actionId)
            && Objects.equals(correlatedEventId, other.correlatedEventId)
            && details.equals(other.details);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            schemaVersion,
            eventId,
            sequenceNumber,
            epochMillis,
            monotonicNanos,
            clientTick,
            moduleName,
            category,
            severity,
            reasonCode,
            message,
            sessionId,
            dimensionId,
            taskId,
            taskGeneration,
            stepId,
            actionId,
            correlatedEventId,
            details);
    }

    @Override
    public String toString() {
        return "DiagnosticsEvent{id=" + eventId
            + ", seq=" + sequenceNumber
            + ", cat=" + category
            + ", reason='" + reasonCode + "'"
            + "}";
    }

    public static final class Builder {

        private int schemaVersion = CURRENT_SCHEMA_VERSION;
        private final String eventId;
        private long sequenceNumber;
        private long epochMillis;
        private long monotonicNanos;
        private long clientTick;
        private final String moduleName;
        private final DiagCategory category;
        private final DiagSeverity severity;
        private String reasonCode = "";
        private String message = "";
        private SessionId sessionId;
        private DimensionId dimensionId;
        private TaskId taskId;
        private TaskGeneration taskGeneration;
        private StepId stepId;
        private ActionId actionId;
        private String correlatedEventId;
        private Map<String, String> details = Collections.emptyMap();

        private Builder(String eventId, String moduleName, DiagCategory category, DiagSeverity severity) {
            this.eventId = eventId;
            this.moduleName = moduleName;
            this.category = category;
            this.severity = severity;
        }

        public Builder schemaVersion(int schemaVersion) {
            this.schemaVersion = schemaVersion;
            return this;
        }

        public Builder sequenceNumber(long sequenceNumber) {
            this.sequenceNumber = sequenceNumber;
            return this;
        }

        public Builder epochMillis(long epochMillis) {
            this.epochMillis = epochMillis;
            return this;
        }

        public Builder monotonicNanos(long monotonicNanos) {
            this.monotonicNanos = monotonicNanos;
            return this;
        }

        public Builder clientTick(long clientTick) {
            this.clientTick = clientTick;
            return this;
        }

        public Builder reasonCode(String reasonCode) {
            this.reasonCode = reasonCode;
            return this;
        }

        public Builder message(String message) {
            this.message = message;
            return this;
        }

        public Builder sessionId(SessionId sessionId) {
            this.sessionId = sessionId;
            return this;
        }

        public Builder dimensionId(DimensionId dimensionId) {
            this.dimensionId = dimensionId;
            return this;
        }

        public Builder taskId(TaskId taskId) {
            this.taskId = taskId;
            return this;
        }

        public Builder taskGeneration(TaskGeneration taskGeneration) {
            this.taskGeneration = taskGeneration;
            return this;
        }

        public Builder stepId(StepId stepId) {
            this.stepId = stepId;
            return this;
        }

        public Builder actionId(ActionId actionId) {
            this.actionId = actionId;
            return this;
        }

        public Builder correlatedEventId(String correlatedEventId) {
            this.correlatedEventId = correlatedEventId;
            return this;
        }

        public Builder details(Map<String, String> details) {
            this.details = details;
            return this;
        }

        public DiagnosticsEvent build() {
            return new DiagnosticsEvent(this);
        }
    }
}
