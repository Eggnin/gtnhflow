package com.gtnhflow.api.publicapi.ui;

import java.util.List;

/**
 * Registry for the four standard UI slots implemented by {@code platform-ui}.
 *
 * <p>Duplicate {@link UiEntryKey} registration MUST fail explicitly; unregistering MUST dispose
 * mounted views and subscriptions (specs/platform-core.md §5).
 */
public interface UiSlotRegistry {

    void register(UiSlotRegistration registration);

    boolean unregister(UiEntryKey key);

    void unregisterAllForPlugin(String pluginId);

    List<UiSlotRegistration> entries(UiSlotKind slotKind);
}
