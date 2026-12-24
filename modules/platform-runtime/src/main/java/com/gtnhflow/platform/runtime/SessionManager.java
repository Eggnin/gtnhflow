package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.internal.probe.ActiveProbePort;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.service.SessionLifecycleListener;

/**
 * Authoritative runtime session & dimension identity manager (ARCHITECTURE_RULES.md §6.1, R03).
 *
 * <p>Allocates a strictly new {@link SessionId} on world join, reconnect, dimension change,
 * respawn, or player entity replacement, immediately invalidating old sessions, active probes, and
 * background calculation versions. Diagnostics failures never block session invalidation.
 */
public final class SessionManager {

    /**
     * Internal hook notified immediately before external listeners when a session is invalidated.
     */
    public interface SessionInvalidationHook {

        void onBeforeSessionInvalidated(SessionId previousSessionId, String reason);
    }

    private final Thread clientThread = Thread.currentThread();
    private final RuntimeFaults faults;
    private final RuntimeClock clock;
    private final RuntimeIdGenerator idGenerator;
    private final DiagnosticsSink diagnosticsSink;
    private final ActiveProbePort activeProbePort;
    private final List<SessionLifecycleListener> listeners = new ArrayList<SessionLifecycleListener>();
    private final List<SessionInvalidationHook> invalidationHooks = new ArrayList<SessionInvalidationHook>();

    private SessionId currentSessionId;
    private DimensionId currentDimensionId;
    private WorldKey currentWorldKey;

    public SessionManager(
        RuntimeClock clock,
        RuntimeIdGenerator idGenerator,
        DiagnosticsSink diagnosticsSink,
        ActiveProbePort activeProbePort) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.diagnosticsSink = Objects.requireNonNull(diagnosticsSink, "diagnosticsSink");
        this.activeProbePort = Objects.requireNonNull(activeProbePort, "activeProbePort");
        this.faults = new RuntimeFaults(clock, idGenerator, diagnosticsSink);
    }

    public Optional<String> lastLifecycleFailure() {
        return Optional.ofNullable(faults.lastFailure());
    }

    private void requireClientThread() {
        if (Thread.currentThread() != clientThread) {
            throw new IllegalStateException("会话切换必须在客户端主线程执行");
        }
    }

    public void addListener(SessionLifecycleListener listener) {
        requireClientThread();
        Objects.requireNonNull(listener, "listener");
        // SessionManager already invokes diagnosticsSink.openWorldSession/closeWorldSession directly;
        // deduplicate when the same DiagnosticsSink instance is also registered as a SessionLifecycleListener.
        if (isSameAsDiagnosticsSink(listener)) {
            return;
        }
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public boolean removeListener(SessionLifecycleListener listener) {
        requireClientThread();
        return listeners.remove(listener);
    }

    void addInvalidationHook(SessionInvalidationHook hook) {
        Objects.requireNonNull(hook, "hook");
        if (!invalidationHooks.contains(hook)) {
            invalidationHooks.add(hook);
        }
    }

    public SessionId onWorldJoined(WorldKey worldKey, DimensionId dimensionId) {
        return transitionSession(worldKey, dimensionId, "WORLD_JOINED");
    }

    public SessionId onReconnected(WorldKey worldKey, DimensionId dimensionId) {
        return transitionSession(worldKey, dimensionId, "RECONNECTED");
    }

    public SessionId onDimensionChanged(DimensionId newDimensionId) {
        return transitionSession(currentWorldKey, newDimensionId, "DIMENSION_CHANGED");
    }

    public SessionId onPlayerRespawned(DimensionId respawnDimensionId) {
        return transitionSession(currentWorldKey, respawnDimensionId, "PLAYER_RESPAWNED");
    }

    public SessionId onPlayerEntityReplaced(DimensionId dimensionId) {
        return transitionSession(currentWorldKey, dimensionId, "PLAYER_ENTITY_REPLACED");
    }

    public SessionId transitionSession(WorldKey worldKey, DimensionId dimensionId, String reason) {
        requireClientThread();
        Objects.requireNonNull(dimensionId, "dimensionId");
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "SESSION_TRANSITION" : reason.trim();
        long epochMillis = clock.epochMillis();

        SessionId previous = currentSessionId;
        SessionId nextSession = idGenerator.nextSessionId();

        if (previous != null) {
            invalidatePreviousSession(previous, effectiveReason, epochMillis);
        }

        currentSessionId = nextSession;
        currentDimensionId = dimensionId;
        currentWorldKey = worldKey;

        safeOpenDiagnosticsWorldSession(nextSession, dimensionId, epochMillis);
        safeInvalidateProbePort(nextSession, dimensionId);

        List<SessionLifecycleListener> snapshot = new ArrayList<SessionLifecycleListener>(listeners);
        for (SessionLifecycleListener listener : snapshot) {
            if (isSameAsDiagnosticsSink(listener)) {
                continue;
            }
            try {
                listener.onSessionStarted(nextSession, dimensionId, epochMillis);
            } catch (RuntimeException | LinkageError failure) {
                faults.report("SESSION_START_LISTENER_FAILED", nextSession, failure);
            }
        }
        return nextSession;
    }

    public void endSession(String reason) {
        requireClientThread();
        if (currentSessionId == null) {
            return;
        }
        String effectiveReason = (reason == null || reason.trim().isEmpty()) ? "SESSION_ENDED" : reason.trim();
        long epochMillis = clock.epochMillis();
        SessionId previous = currentSessionId;
        currentSessionId = null;
        currentDimensionId = null;
        currentWorldKey = null;
        invalidatePreviousSession(previous, effectiveReason, epochMillis);
    }

    public Optional<SessionId> currentSessionId() {
        return Optional.ofNullable(currentSessionId);
    }

    public Optional<DimensionId> currentDimensionId() {
        return Optional.ofNullable(currentDimensionId);
    }

    public Optional<WorldKey> currentWorldKey() {
        return Optional.ofNullable(currentWorldKey);
    }

    public boolean isSessionActive(SessionId sessionId) {
        return sessionId != null && sessionId.equals(currentSessionId);
    }

    /**
     * Checks whether a background computation anchored to {@code requestSessionId} and
     * {@code requestVersion} is still fresh relative to the current session and latest version (R03).
     */
    public boolean isAsyncResultValid(
        SessionId requestSessionId,
        AsyncRequestVersion requestVersion,
        AsyncRequestVersion latestVersion) {
        Objects.requireNonNull(requestVersion, "requestVersion");
        Objects.requireNonNull(latestVersion, "latestVersion");
        if (!isSessionActive(requestSessionId)) {
            return false;
        }
        return !requestVersion.isStaleComparedTo(latestVersion);
    }

    private void invalidatePreviousSession(SessionId previous, String reason, long epochMillis) {
        List<SessionInvalidationHook> hooks = new ArrayList<SessionInvalidationHook>(invalidationHooks);
        for (SessionInvalidationHook hook : hooks) {
            try {
                hook.onBeforeSessionInvalidated(previous, reason);
            } catch (RuntimeException | LinkageError failure) {
                faults.report("SESSION_REVOCATION_FAILED", previous, failure);
            }
        }

        List<SessionLifecycleListener> snapshot = new ArrayList<SessionLifecycleListener>(listeners);
        for (SessionLifecycleListener listener : snapshot) {
            if (isSameAsDiagnosticsSink(listener)) {
                continue;
            }
            try {
                listener.onSessionInvalidated(previous, reason, epochMillis);
            } catch (RuntimeException | LinkageError failure) {
                faults.report("SESSION_END_LISTENER_FAILED", previous, failure);
            }
        }

        safeCloseDiagnosticsWorldSession(previous, reason, epochMillis);
    }

    private boolean isSameAsDiagnosticsSink(SessionLifecycleListener listener) {
        return listener == diagnosticsSink || diagnosticsSink.equals(listener);
    }

    private void safeInvalidateProbePort(SessionId nextSession, DimensionId nextDimension) {
        try {
            activeProbePort.invalidateForSessionChange(nextSession, nextDimension);
        } catch (RuntimeException | LinkageError failure) {
            faults.report("PROBE_INVALIDATION_FAILED", nextSession, failure);
        }
    }

    private void safeOpenDiagnosticsWorldSession(SessionId sessionId, DimensionId dimensionId, long epochMillis) {
        try {
            diagnosticsSink.openWorldSession(sessionId, dimensionId, epochMillis);
        } catch (RuntimeException | LinkageError failure) {
            faults.report("WORLD_ARCHIVE_OPEN_FAILED", sessionId, failure);
        }
    }

    private void safeCloseDiagnosticsWorldSession(SessionId sessionId, String reason, long epochMillis) {
        try {
            diagnosticsSink.closeWorldSession(sessionId, reason, epochMillis);
        } catch (RuntimeException | LinkageError failure) {
            faults.report("WORLD_ARCHIVE_CLOSE_FAILED", sessionId, failure);
        }
    }
}
