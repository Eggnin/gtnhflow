package com.gtnhflow.api.publicapi.task;

/**
 * Pluggable feature module SPI. Feature plugins implement this interface and are wired exclusively
 * by {@code app-bootstrap} (ARCHITECTURE_RULES.md §1.2-§1.3).
 */
public interface FlowPlugin {

    String pluginId();

    String displayNameKey();

    void onEnable(FlowPluginContext context);

    void onDisable();
}
