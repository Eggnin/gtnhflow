package com.gtnhflow.api.publicapi.ui;

import java.util.Objects;

/**
 * Unique composite key {@code (pluginId, entryId)} for UI slot registration and cleanup.
 */
public final class UiEntryKey {

    private final String pluginId;
    private final String entryId;

    public UiEntryKey(String pluginId, String entryId) {
        this.pluginId = requireNonBlank(pluginId, "pluginId");
        this.entryId = requireNonBlank(entryId, "entryId");
    }

    public String pluginId() {
        return pluginId;
    }

    public String entryId() {
        return entryId;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof UiEntryKey)) {
            return false;
        }
        UiEntryKey other = (UiEntryKey) o;
        return pluginId.equals(other.pluginId) && entryId.equals(other.entryId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(pluginId, entryId);
    }

    @Override
    public String toString() {
        return pluginId + ":" + entryId;
    }
}
