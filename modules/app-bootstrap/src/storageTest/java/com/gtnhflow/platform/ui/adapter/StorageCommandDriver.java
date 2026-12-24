package com.gtnhflow.platform.ui.adapter;

/** Bypasses only the local player's chat rendering in offline assembly tests. */
public final class StorageCommandDriver {

    private StorageCommandDriver() {}

    public static String run(LocalStorageCommand command, String... arguments) {
        return String.join(" ", command.execute(arguments));
    }
}
