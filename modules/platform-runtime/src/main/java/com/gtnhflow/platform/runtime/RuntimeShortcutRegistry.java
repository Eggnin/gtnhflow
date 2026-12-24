package com.gtnhflow.platform.runtime;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;

/**
 * Pure-Java logical shortcut registry backed by {@link ConfigService} (zero LWJGL/MC types).
 */
public final class RuntimeShortcutRegistry {

    public static final String CONFIG_NAMESPACE = "platform.shortcuts";
    public static final String ACTION_EMERGENCY_STOP = "platform.emergency_stop";
    public static final String ACTION_TOGGLE_PANEL = "platform.toggle_panel";
    public static final String ACTION_OPEN_RESTRICTIONS = "platform.open_restrictions";

    private final ConfigService configService;
    private final Map<String, String> defaultBindings = new LinkedHashMap<String, String>();

    public RuntimeShortcutRegistry(ConfigService configService) {
        this.configService = Objects.requireNonNull(configService, "configService");
        defaultBindings.put(ACTION_EMERGENCY_STOP, "KEY_END");
        defaultBindings.put(ACTION_TOGGLE_PANEL, "KEY_G");
        defaultBindings.put(ACTION_OPEN_RESTRICTIONS, "KEY_R");
    }

    public void registerDefault(String actionName, String keyName) {
        defaultBindings.put(requireNonBlank(actionName, "actionName"), requireNonBlank(keyName, "keyName"));
    }

    public void bind(String actionName, String keyName) {
        String cleanAction = requireNonBlank(actionName, "actionName");
        String cleanKey = requireNonBlank(keyName, "keyName");
        ConfigSnapshot current = configService.read(ConfigScope.GLOBAL, null, CONFIG_NAMESPACE);
        Map<String, String> updated = new LinkedHashMap<String, String>(current.entries());
        updated.put(cleanAction, cleanKey);
        configService.write(new ConfigSnapshot(
            configService.currentFormatVersion(CONFIG_NAMESPACE),
            ConfigScope.GLOBAL,
            null,
            CONFIG_NAMESPACE,
            updated));
    }

    public Optional<String> bindingFor(String actionName) {
        String cleanAction = requireNonBlank(actionName, "actionName");
        ConfigSnapshot current = configService.read(ConfigScope.GLOBAL, null, CONFIG_NAMESPACE);
        String configured = current.entries().get(cleanAction);
        if (configured != null) {
            return Optional.of(configured);
        }
        return Optional.ofNullable(defaultBindings.get(cleanAction));
    }

    public Map<String, String> effectiveBindings() {
        Map<String, String> merged = new LinkedHashMap<String, String>(defaultBindings);
        ConfigSnapshot current = configService.read(ConfigScope.GLOBAL, null, CONFIG_NAMESPACE);
        merged.putAll(current.entries());
        return Collections.unmodifiableMap(merged);
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }
}
