package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;

/** Main-thread, session-only grants. A view grant never implies withdrawal permission. */
public final class SessionStorageViews {

    private final SessionManager sessions;
    private final RuntimeClock clock;
    private final RuntimeIdGenerator ids;
    private final DiagnosticsSink diagnostics;
    private final Map<BlockPos3, Set<TargetRef>> grants = new HashMap<>();
    private final Set<TargetRef> transfers = new HashSet<>();
    private final Set<TargetRef> windows = new HashSet<>();
    private SessionId invalidated;

    SessionStorageViews(SessionManager sessions, RuntimeClock clock, RuntimeIdGenerator ids, DiagnosticsSink diagnostics) {
        this.sessions = sessions;
        this.clock = clock;
        this.ids = ids;
        this.diagnostics = diagnostics;
        sessions.addInvalidationHook((previous, reason) -> {
            // The manager may still expose the old identity during later teardown callbacks.
            invalidated = previous;
            grants.clear();
            transfers.clear();
            windows.clear();
        });
    }

    /** Cheap candidate filter only. Authorization always requires contains on the resolved instance. */
    public boolean hasPosition(BlockPos3 pos) {
        return grants.containsKey(pos);
    }

    public boolean contains(TargetRef ref) {
        return eligible(ref) && grants.getOrDefault(ref.position(), Collections.emptySet()).contains(ref);
    }

    /** Display the player's explicit grants, never an assertion about a live block or effective area policy. */
    public List<TargetRef> grantedTargets() {
        List<TargetRef> copy = new ArrayList<>();
        for (Set<TargetRef> group : grants.values()) {
            for (TargetRef ref : group) if (eligible(ref)) copy.add(ref);
        }
        copy.sort(Comparator.comparingInt((TargetRef ref) -> ref.position().x())
            .thenComparingInt(ref -> ref.position().y()).thenComparingInt(ref -> ref.position().z())
            .thenComparing(ref -> ref.endpointId().orElse("")).thenComparingLong(TargetRef::instanceVersion));
        return Collections.unmodifiableList(copy);
    }

    /** Trusted player input only. This control is never passed to plugin contexts. */
    public boolean allowWithdrawal(TargetRef target) {
        if (!eligible(target)) return false;
        change(target, true);
        transfers.add(target);
        record(target, "SESSION_WITHDRAWAL_GRANTED", DiagSeverity.INFO);
        return true;
    }

    public boolean withdrawalAllowed(TargetRef ref) {
        return contains(ref) && transfers.contains(ref);
    }

    /** Host-only, tied to a single physical instance. Never grants direct block interaction. */
    public boolean allowWindow(TargetRef target) {
        if (!eligible(target) || target.endpointId().isPresent()) return false;
        change(target, true);
        windows.add(target);
        record(target, "SESSION_WINDOW_GRANTED", DiagSeverity.INFO);
        return true;
    }

    public boolean windowAllowed(TargetRef target) {
        return contains(target) && windows.contains(target);
    }

    public void change(TargetRef ref, boolean allow) {
        if (!eligible(ref)) {
            record(ref, "SESSION_VIEW_INVALID_TARGET", DiagSeverity.WARN);
            return;
        }
        if (allow) {
            grants.computeIfAbsent(ref.position(), pos -> new HashSet<>()).add(ref);
        } else {
            if (windows.remove(ref)) record(ref, "SESSION_WINDOW_REVOKED", DiagSeverity.INFO);
            if (transfers.remove(ref)) record(ref, "SESSION_WITHDRAWAL_REVOKED", DiagSeverity.INFO);
            Set<TargetRef> atPosition = grants.get(ref.position());
            if (atPosition != null && atPosition.remove(ref) && atPosition.isEmpty()) {
                grants.remove(ref.position());
            }
        }
        record(ref, allow ? "SESSION_VIEW_GRANTED" : "SESSION_VIEW_REVOKED", DiagSeverity.INFO);
    }

    private boolean eligible(TargetRef ref) {
        return ref != null && (!ref.endpointId().isPresent() || ref.endpointId().get().matches("gt_cover_side_[0-5]")
                || "held".equals(ref.endpointId().get()) && "storage.portable".equals(ref.resourceKey().namespace()))
            && !ref.sessionId().equals(invalidated) && sessions.isSessionActive(ref.sessionId())
            && ref.dimensionId().equals(sessions.currentDimensionId().orElse(null))
            && ref.dimensionId().equals(ref.resourceKey().dimensionId());
    }

    private void record(TargetRef ref, String code, DiagSeverity severity) {
        try {
            long sequence = ids.nextEventSequence();
            DiagnosticsEvent.Builder event = DiagnosticsEvent.builder(
                ids.nextEventId(sequence), "platform-runtime", DiagCategory.UI_ACTION, severity)
                .sequenceNumber(sequence)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .reasonCode(code)
                .message(code)
                .details(Collections.singletonMap("target", String.valueOf(ref)));
            sessions.currentSessionId().ifPresent(event::sessionId);
            sessions.currentDimensionId().ifPresent(event::dimensionId);
            diagnostics.record(event.build());
        } catch (RuntimeException ignored) {
            // A failed diagnostic must never undo a player's revocation.
        }
    }
}
