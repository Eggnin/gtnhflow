package com.gtnhflow.api.publicapi.ui;

/**
 * Lifecycle handle for a mounted slot view so plugin unregistration disposes views and
 * subscriptions completely (specs/platform-core.md §5).
 */
public interface UiViewHandle {

    UiEntryKey entryKey();

    default UiPanelModel panel() {
        return UiPanelModel.EMPTY;
    }

    default void onCommand(UiCommand command) {
        // Legacy views have no panel commands.
    }

    void onDispose();
}
