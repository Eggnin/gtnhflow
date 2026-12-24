package com.gtnhflow.api.publicapi.service;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;

/**
 * Host-driven session transition callback contract exposed in {@code platform-api-public} so
 * {@code platform-diagnostics} (which cannot depend on {@code api-internal}) and all platform
 * modules can open/close world-session archives and invalidate caches uniformly
 * (ARCHITECTURE_RULES.md §6.1, specs/platform-diagnostics.md §1). Implementations may change
 * service state. Never pass one as the query object in plugin, task, gate, or UI contexts.
 */
public interface SessionLifecycleListener {

    void onSessionStarted(SessionId sessionId, DimensionId dimensionId, long epochMillis);

    void onSessionInvalidated(SessionId previousSessionId, String reason, long epochMillis);
}
