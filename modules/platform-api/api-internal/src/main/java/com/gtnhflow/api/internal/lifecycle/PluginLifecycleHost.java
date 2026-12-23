package com.gtnhflow.api.internal.lifecycle;

import java.util.Set;

import com.gtnhflow.api.publicapi.task.FlowPlugin;

/**
 * Restricted plugin registration port implemented by {@code platform-runtime} and invoked
 * exclusively by {@code app-bootstrap} (ARCHITECTURE_RULES.md §1.3).
 */
public interface PluginLifecycleHost {

    void registerPlugin(FlowPlugin plugin);

    boolean unregisterPlugin(String pluginId);

    Set<String> registeredPluginIds();
}
