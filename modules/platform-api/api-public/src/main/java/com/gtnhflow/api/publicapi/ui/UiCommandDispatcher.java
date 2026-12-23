package com.gtnhflow.api.publicapi.ui;

/**
 * Command channel from UI components to plugin/runtime handlers.
 */
public interface UiCommandDispatcher {

    void dispatch(UiCommand command);
}
