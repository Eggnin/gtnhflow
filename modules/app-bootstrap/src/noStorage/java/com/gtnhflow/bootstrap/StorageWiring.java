package com.gtnhflow.bootstrap;

import com.gtnhflow.platform.perception.WorldProbeAccess;

/** Zero-plugin assembly contains no dependency on the optional storage plugin. */
final class StorageWiring {

    static final boolean ENABLED = false;

    private StorageWiring() {}

    static void install(ClientPlatform platform, WorldProbeAccess world, ClientPlatform.Clock clock) {
        // No local command and no active window transport in this build.
    }
}
