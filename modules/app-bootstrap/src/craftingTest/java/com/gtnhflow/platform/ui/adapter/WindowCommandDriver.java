package com.gtnhflow.platform.ui.adapter;

/** Exercise the trusted local command without a Minecraft chat screen. */
public final class WindowCommandDriver {

    private WindowCommandDriver() {}

    public static String run(LocalWindowCommand command, String... arguments) {
        return command.execute(arguments);
    }
}
