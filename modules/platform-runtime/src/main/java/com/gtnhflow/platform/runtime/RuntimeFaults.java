package com.gtnhflow.platform.runtime;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.id.SessionId;

/** Lifecycle and revocation failures must remain observable even if the archive itself fails. */
final class RuntimeFaults {
    private final RuntimeClock clock;
    private final RuntimeIdGenerator ids;
    private final DiagnosticsSink sink;
    private String lastFailure;

    RuntimeFaults(RuntimeClock clock, RuntimeIdGenerator ids, DiagnosticsSink sink) {
        this.clock = clock;
        this.ids = ids;
        this.sink = sink;
    }

    String lastFailure() {
        return lastFailure;
    }

    void report(String code, SessionId session, Throwable failure) {
        lastFailure = code + " " + failure.getClass().getName();
        try {
            long seq = ids.nextEventSequence();
            Map<String, String> details = new LinkedHashMap<>();
            describe(details, failure);
            sink.record(DiagnosticsEvent.builder(ids.nextEventId(seq), "platform-runtime",
                DiagCategory.UNCAUGHT_ERROR, DiagSeverity.ERROR).sequenceNumber(seq)
                .epochMillis(clock.epochMillis()).monotonicNanos(clock.monotonicNanos()).clientTick(clock.clientTick())
                .sessionId(session).reasonCode(code).message(lastFailure).details(details).build());
        } catch (RuntimeException | LinkageError unavailable) {
            // Do not call the sink recursively or wait on a failing writer.
            lastFailure += " / DIAGNOSTICS_UNAVAILABLE " + unavailable.getClass().getName();
        }
    }

    static void describe(Map<String, String> details, Throwable failure) {
        details.put("exceptionType", failure.getClass().getName());
        details.put("thread", Thread.currentThread().getName());
        // Copy stack frames without arbitrary exception text or retaining a live throwable.
        StringBuilder trace = new StringBuilder();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
            if (trace.length() > 0) trace.append("Caused by ");
            trace.append(cause.getClass().getName()).append('\n');
            for (StackTraceElement frame : cause.getStackTrace()) {
                trace.append("  at ").append(frame).append('\n');
            }
        }
        details.put("stackTrace", trace.toString());
    }
}
