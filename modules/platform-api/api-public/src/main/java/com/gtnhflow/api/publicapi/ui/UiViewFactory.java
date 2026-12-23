package com.gtnhflow.api.publicapi.ui;

/**
 * Factory supplied by a plugin to instantiate a view inside a platform UI slot.
 */
public interface UiViewFactory {

    UiViewHandle create(UiKit kit, UiCommandDispatcher dispatcher);
}
