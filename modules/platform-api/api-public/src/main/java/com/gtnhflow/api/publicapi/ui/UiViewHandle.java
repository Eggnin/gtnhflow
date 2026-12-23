package com.gtnhflow.api.publicapi.ui;

/**
 * Lifecycle handle for a mounted slot view so plugin unregistration disposes views and
 * subscriptions completely (specs/platform-core.md §5).
 */
public interface UiViewHandle {

    UiEntryKey entryKey();

    void onDispose();
}
