package com.gtnhflow.platform.diagnostics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.task.TaskState;

/**
 * Primary-cause-first analyzer for post-mortem task {@code summary.md} generation
 * (specs/platform-diagnostics.md §4, docs/ACCEPTANCE.md D01).
 *
 * <p>Locks onto the earliest decisive failure along correlated events so subsequent window-close,
 * teardown, or secondary exceptions never overwrite the true root cause.
 */
final class RootCauseAnalyzer {

    private static final String[] CLEANUP_TOKENS = {
        "CLOSE_WINDOW",
        "CLEANUP",
        "TEARDOWN",
        "FINALIZE",
        "SECONDARY",
        "POST_FAIL",
        "ON_CLOSE"
    };

    private static final String[] TRANSIENT_DEFERRAL_CODES = {
        "EVIDENCE_STALE",
        "EVIDENCE_REFRESH_REQUIRED",
        "ACTIVE_PROBE_REQUIRED",
        "PROBE_DEFERRED"
    };

    private static final String[] EXTERNAL_TOKENS = {
        "EXTERNAL_INVENTORY_MUTATION",
        "EXTERNAL_MUTATION",
        "EXTERNAL_INTERFERENCE",
        "EXTERNAL_PIPE",
        "EXTERNAL_MOD"
    };

    private static final String[] MACHINE_FAULT_TOKENS = {
        "MACHINE_",
        "MAINTENANCE",
        "UNFORMED",
        "STRUCTURE_INCOMPLETE",
        "NO_POWER",
        "POWER_INSUFFICIENT",
        "LOW_POWER",
        "MUFFLER_BLOCKED",
        "EXHAUST_BLOCKED",
        "MACHINE_DISABLED",
        "NOT_ALLOWED_TO_WORK",
        "DEVICE_FAULT",
        "HARDWARE_FAULT",
        "DEVICE_STALLED"
    };

    private static final String[] WHITELIST_TOKENS = {
        "WHITELIST",
        "UNSUPPORTED_",
        "OUT_OF_SCOPE",
        "BOUNDARY_EXCEEDED",
        "DISALLOWED_TARGET",
        "UNBOUND_HATCH",
        "UNBOUND_CHAMBER",
        "UNBOUND_ENDPOINT",
        "AMBIGUOUS_ROUTE"
    };

    private static final String[] PLAYER_ENV_TOKENS = {
        "OBSTRUCT",
        "BLOCKED",
        "UNREACHABLE",
        "ELEVATION",
        "SUSPENDED",
        "ACCESS_DENIED",
        "UNAUTHORIZED",
        "READ_ONLY",
        "NO_PERMISSION",
        "OUT_OF_RANGE",
        "CHUNK_UNLOADED",
        "INVENTORY_FULL",
        "CURSOR_OCCUPIED",
        "TARGET_MISSING",
        "PATH_BLOCKED",
        "NO_SOLID_GROUND",
        "NO_CLEAR_FACE",
        "SPATIAL_ACCESS",
        "PROTECTED_REGION",
        "PARTIAL_PROTECTION"
    };

    private static final String[] INTERNAL_ERROR_TOKENS = {
        "INTERNAL_",
        "INVARIANT",
        "RULE_EXCEPTION",
        "DUPLICATE_RULE",
        "UNCAUGHT",
        "ASSERTION",
        "NULL_POINTER",
        "ILLEGAL_STATE"
    };

    private static final String[] UNRESOLVED_TOKENS = {
        "MUTATION_UNRESOLVED",
        "UNKNOWN",
        "TIMEOUT",
        "EVIDENCE_UNKNOWN",
        "EVIDENCE_STALE",
        "EVIDENCE_CONFLICTING",
        "UNRESOLVED"
    };

    private final PrivacySanitizer sanitizer;

    RootCauseAnalyzer(PrivacySanitizer sanitizer) {
        this.sanitizer = sanitizer;
    }

    RootCauseAnalysis analyze(
        List<DiagnosticsEvent> taskEvents,
        TaskState terminalState,
        String reportedRootCauseCode,
        String reportedSummaryText) {
        if (terminalState == TaskState.SUCCEEDED) {
            String note = reportedSummaryText == null || reportedSummaryText.trim().isEmpty()
                ? "任务已按预期正常完成，无决定性故障。"
                : sanitizer.sanitizeFreeText(reportedSummaryText.trim());
            return new RootCauseAnalysis(
                true,
                RootCauseBucket.TO_BE_CONFIRMED,
                reportedRootCauseCode == null ? "" : reportedRootCauseCode.trim(),
                note,
                null,
                Collections.<DiagnosticsEvent>emptyList());
        }

        List<DiagnosticsEvent> events = taskEvents == null
            ? Collections.<DiagnosticsEvent>emptyList()
            : taskEvents;
        Map<String, DiagnosticsEvent> byId = new HashMap<String, DiagnosticsEvent>(events.size());
        for (DiagnosticsEvent event : events) {
            byId.put(event.eventId(), event);
        }

        List<DiagnosticsEvent> decisiveCandidates = new ArrayList<DiagnosticsEvent>();
        List<DiagnosticsEvent> fallbackErrorCandidates = new ArrayList<DiagnosticsEvent>();

        for (int i = 0; i < events.size(); i++) {
            DiagnosticsEvent event = events.get(i);
            if (!isFailureSignal(event)) {
                continue;
            }
            boolean cleanup = isCleanupOrTeardownEvent(event);
            boolean transientDeferral = isTransientDeferral(event, events, i);
            if (!cleanup && !transientDeferral) {
                decisiveCandidates.add(event);
            } else {
                fallbackErrorCandidates.add(event);
            }
        }

        DiagnosticsEvent primary = null;
        if (!decisiveCandidates.isEmpty()) {
            primary = backtrackCorrelationRoot(decisiveCandidates.get(0), byId);
        } else if (!fallbackErrorCandidates.isEmpty()) {
            primary = backtrackCorrelationRoot(fallbackErrorCandidates.get(0), byId);
        }

        List<DiagnosticsEvent> secondary = new ArrayList<DiagnosticsEvent>();
        if (primary != null) {
            boolean seenPrimary = false;
            for (DiagnosticsEvent event : events) {
                if (event.eventId().equals(primary.eventId())) {
                    seenPrimary = true;
                    continue;
                }
                if (seenPrimary && (isFailureSignal(event) || isCleanupOrTeardownEvent(event))) {
                    secondary.add(event);
                }
            }
        }

        if (primary != null) {
            String primaryCode = primary.reasonCode().isEmpty()
                ? primary.category().name()
                : primary.reasonCode();
            RootCauseBucket bucket = classify(primary.category(), primaryCode, primary.details(), primary.message());
            String explanation = buildExplanation(primary, reportedSummaryText);
            return new RootCauseAnalysis(false, bucket, primaryCode, explanation, primary, secondary);
        }

        String fallbackCode = reportedRootCauseCode == null ? "" : reportedRootCauseCode.trim();
        String fallbackText = reportedSummaryText == null ? "" : sanitizer.sanitizeFreeText(reportedSummaryText.trim());
        RootCauseBucket bucket = fallbackCode.isEmpty() && fallbackText.isEmpty()
            ? RootCauseBucket.TO_BE_CONFIRMED
            : classify(null, fallbackCode, Collections.<String, String>emptyMap(), fallbackText);
        String explanation = fallbackText.isEmpty()
            ? (terminalState == TaskState.CANCELLED ? "任务已取消，时间线中未记录前置失败事件。" : "证据不足，需结合时间线与快照进一步确认。")
            : fallbackText;
        return new RootCauseAnalysis(false, bucket, fallbackCode, explanation, null, secondary);
    }

    private DiagnosticsEvent backtrackCorrelationRoot(DiagnosticsEvent candidate, Map<String, DiagnosticsEvent> byId) {
        DiagnosticsEvent current = candidate;
        Set<String> visited = new HashSet<String>();
        visited.add(current.eventId());
        while (current.correlatedEventId().isPresent()) {
            String parentId = current.correlatedEventId().get();
            if (!visited.add(parentId)) {
                break;
            }
            DiagnosticsEvent parent = byId.get(parentId);
            if (parent == null || !isFailureSignal(parent) || isCleanupOrTeardownEvent(parent)) {
                break;
            }
            current = parent;
        }
        return current;
    }

    private boolean isFailureSignal(DiagnosticsEvent event) {
        DiagCategory cat = event.category();
        DiagSeverity sev = event.severity();
        String code = event.reasonCode().toUpperCase(Locale.ROOT);

        if (cat == DiagCategory.DIAGNOSTICS_HEALTH) {
            return false;
        }
        if (cat == DiagCategory.GATE_REJECT) {
            return true;
        }
        if (cat == DiagCategory.EXTERNAL_MUTATION) {
            return true;
        }
        if (cat == DiagCategory.UNCAUGHT_ERROR) {
            return true;
        }
        if (sev == DiagSeverity.ERROR || sev == DiagSeverity.CRITICAL) {
            return true;
        }
        if (cat == DiagCategory.ACTION_TRACE
            && (code.contains("REJECT") || code.contains("FAIL") || code.contains("TIMEOUT") || code.contains("UNKNOWN"))) {
            return true;
        }
        if (cat == DiagCategory.CONTAINER_OP
            && (code.contains("MUTATION_UNRESOLVED") || code.contains("MISMATCH") || code.contains("REJECT") || code.contains("FAIL"))) {
            return true;
        }
        if (cat == DiagCategory.NAV_TRACE
            && (code.contains("BLOCKED") || code.contains("OBSTRUCT") || code.contains("UNREACHABLE")
                || code.contains("ELEVATION") || code.contains("SUSPENDED"))) {
            return true;
        }
        if (cat == DiagCategory.TASK_LIFECYCLE
            && (code.contains("FAIL") || code.contains("ABORT") || code.contains("CONFLICT"))) {
            return true;
        }
        return false;
    }

    private boolean isCleanupOrTeardownEvent(DiagnosticsEvent event) {
        String code = event.reasonCode().toUpperCase(Locale.ROOT);
        for (int i = 0; i < CLEANUP_TOKENS.length; i++) {
            if (code.contains(CLEANUP_TOKENS[i])) {
                return true;
            }
        }
        String phase = event.details().get("phase");
        if (phase != null) {
            String upperPhase = phase.toUpperCase(Locale.ROOT);
            for (int i = 0; i < CLEANUP_TOKENS.length; i++) {
                if (upperPhase.contains(CLEANUP_TOKENS[i])) {
                    return true;
                }
            }
        }
        String secondaryFlag = event.details().get("secondary");
        return "true".equalsIgnoreCase(secondaryFlag);
    }

    private boolean isTransientDeferral(DiagnosticsEvent event, List<DiagnosticsEvent> allEvents, int index) {
        String code = event.reasonCode().toUpperCase(Locale.ROOT);
        boolean matchesDeferral = false;
        for (int i = 0; i < TRANSIENT_DEFERRAL_CODES.length; i++) {
            if (code.contains(TRANSIENT_DEFERRAL_CODES[i])) {
                matchesDeferral = true;
                break;
            }
        }
        if (!matchesDeferral) {
            return false;
        }
        // If a subsequent non-cleanup decisive failure happened later, treat the earlier refresh deferral as transient
        for (int j = index + 1; j < allEvents.size(); j++) {
            DiagnosticsEvent later = allEvents.get(j);
            if (isFailureSignal(later) && !isCleanupOrTeardownEvent(later)) {
                String laterCode = later.reasonCode().toUpperCase(Locale.ROOT);
                boolean laterIsAlsoDeferral = false;
                for (int k = 0; k < TRANSIENT_DEFERRAL_CODES.length; k++) {
                    if (laterCode.contains(TRANSIENT_DEFERRAL_CODES[k])) {
                        laterIsAlsoDeferral = true;
                        break;
                    }
                }
                if (!laterIsAlsoDeferral) {
                    return true;
                }
            }
        }
        return false;
    }

    RootCauseBucket classify(
        DiagCategory category,
        String reasonCode,
        Map<String, String> details,
        String message) {
        String upperCode = reasonCode == null ? "" : reasonCode.toUpperCase(Locale.ROOT);
        String upperMessage = message == null ? "" : message.toUpperCase(Locale.ROOT);

        // Spec §2: MUTATION_UNRESOLVED must never arbitrarily blame external pipes
        if (upperCode.contains("MUTATION_UNRESOLVED")) {
            return RootCauseBucket.TO_BE_CONFIRMED;
        }

        if (category == DiagCategory.EXTERNAL_MUTATION || matchesAny(upperCode, EXTERNAL_TOKENS)) {
            return RootCauseBucket.EXTERNAL_INTERFERENCE;
        }

        if (matchesAny(upperCode, WHITELIST_TOKENS)) {
            return RootCauseBucket.OUT_OF_WHITELIST;
        }

        if (matchesAny(upperCode, MACHINE_FAULT_TOKENS)) {
            return RootCauseBucket.MACHINE_FAULT;
        }

        if (matchesAny(upperCode, PLAYER_ENV_TOKENS)) {
            return RootCauseBucket.PLAYER_ENVIRONMENT;
        }

        if (category == DiagCategory.UNCAUGHT_ERROR || matchesAny(upperCode, INTERNAL_ERROR_TOKENS)) {
            return RootCauseBucket.INTERNAL_MOD_ERROR;
        }

        if (matchesAny(upperCode, UNRESOLVED_TOKENS)) {
            return RootCauseBucket.TO_BE_CONFIRMED;
        }

        // Secondary check against explicit gate/detail hints
        if (details != null && !details.isEmpty()) {
            String detailGate = details.get("gateId");
            if ("G02".equalsIgnoreCase(detailGate)) {
                return RootCauseBucket.PLAYER_ENVIRONMENT;
            }
            if ("G03".equalsIgnoreCase(detailGate)) {
                return RootCauseBucket.OUT_OF_WHITELIST;
            }
            if ("G05".equalsIgnoreCase(detailGate)) {
                return RootCauseBucket.PLAYER_ENVIRONMENT;
            }
            String causeHint = details.get("causeCategory");
            if (causeHint != null) {
                String upperHint = causeHint.toUpperCase(Locale.ROOT);
                if (matchesAny(upperHint, EXTERNAL_TOKENS)) {
                    return RootCauseBucket.EXTERNAL_INTERFERENCE;
                }
                if (matchesAny(upperHint, MACHINE_FAULT_TOKENS)) {
                    return RootCauseBucket.MACHINE_FAULT;
                }
                if (matchesAny(upperHint, WHITELIST_TOKENS)) {
                    return RootCauseBucket.OUT_OF_WHITELIST;
                }
                if (matchesAny(upperHint, PLAYER_ENV_TOKENS)) {
                    return RootCauseBucket.PLAYER_ENVIRONMENT;
                }
                if (matchesAny(upperHint, INTERNAL_ERROR_TOKENS)) {
                    return RootCauseBucket.INTERNAL_MOD_ERROR;
                }
            }
        }

        if (matchesAny(upperMessage, MACHINE_FAULT_TOKENS)) {
            return RootCauseBucket.MACHINE_FAULT;
        }
        if (matchesAny(upperMessage, WHITELIST_TOKENS)) {
            return RootCauseBucket.OUT_OF_WHITELIST;
        }
        if (matchesAny(upperMessage, PLAYER_ENV_TOKENS)) {
            return RootCauseBucket.PLAYER_ENVIRONMENT;
        }

        return RootCauseBucket.TO_BE_CONFIRMED;
    }

    private String buildExplanation(DiagnosticsEvent primary, String reportedSummaryText) {
        String primaryMsg = sanitizer.sanitizeFreeText(primary.message().trim());
        if (!primaryMsg.isEmpty()) {
            return primaryMsg;
        }
        if (reportedSummaryText != null && !reportedSummaryText.trim().isEmpty()) {
            return sanitizer.sanitizeFreeText(reportedSummaryText.trim());
        }
        return "事件 " + primary.eventId() + " (" + primary.category() + ":" + primary.reasonCode() + ") 触发任务中断。";
    }

    private static boolean matchesAny(String text, String[] tokens) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (int i = 0; i < tokens.length; i++) {
            if (text.contains(tokens[i])) {
                return true;
            }
        }
        return false;
    }
}
