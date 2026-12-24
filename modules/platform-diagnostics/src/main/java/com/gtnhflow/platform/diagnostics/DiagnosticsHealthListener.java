package com.gtnhflow.platform.diagnostics;

import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;

/**
 * Independent health alert listener notified on diagnostics queue high-watermark,
 * disk write failure, and recovery transitions (specs/platform-diagnostics.md §3.3).
 */
public interface DiagnosticsHealthListener {

    void onHealthChanged(DiagnosticsHealthSnapshot snapshot);

    static DiagnosticsHealthListener noop() {
        return new DiagnosticsHealthListener() {

            @Override
            public void onHealthChanged(DiagnosticsHealthSnapshot snapshot) {
                // intentionally no-op
            }
        };
    }
}
