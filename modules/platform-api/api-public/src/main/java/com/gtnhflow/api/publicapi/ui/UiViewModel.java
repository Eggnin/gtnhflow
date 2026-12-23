package com.gtnhflow.api.publicapi.ui;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;

/**
 * Marker contract for deeply immutable UI view models carrying monotonic request versions so
 * stale background computations never overwrite newer selections (ARCHITECTURE_RULES.md §2.3 & §3.2).
 */
public interface UiViewModel {

    AsyncRequestVersion version();
}
