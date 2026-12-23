package com.gtnhflow.api.internal.lifecycle;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;

/**
 * Session transition callback contract for invalidating caches, active probes, and pending tasks
 * immediately on world join, reconnect, dimension change, or respawn (ARCHITECTURE_RULES.md §6.1).
 */
public interface SessionLifecycleListener {

    void onSessionStarted(SessionId sessionId, DimensionId dimensionId);

    void onSessionInvalidated(SessionId previousSessionId, String reason);
}
