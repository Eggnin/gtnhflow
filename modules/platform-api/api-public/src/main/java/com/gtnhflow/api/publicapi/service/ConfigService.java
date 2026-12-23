package com.gtnhflow.api.publicapi.service;

import com.gtnhflow.api.publicapi.id.WorldKey;

/**
 * Versioned scoped configuration service implemented by {@code platform-runtime}.
 *
 * <p>Uninstalling a plugin MUST preserve its persisted profile untouched (specs/platform-core.md §4).
 */
public interface ConfigService {

    ConfigSnapshot read(ConfigScope scope, WorldKey worldKey, String namespace);

    void write(ConfigSnapshot snapshot);

    int currentFormatVersion(String namespace);
}
