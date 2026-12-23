package com.gtnhflow.api.publicapi.service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.id.WorldKey;

/**
 * Deeply immutable versioned configuration snapshot (specs/platform-core.md §4).
 */
public final class ConfigSnapshot {

    private final int formatVersion;
    private final ConfigScope scope;
    private final WorldKey worldKey;
    private final String namespace;
    private final Map<String, String> entries;

    public ConfigSnapshot(
        int formatVersion,
        ConfigScope scope,
        WorldKey worldKey,
        String namespace,
        Map<String, String> entries) {
        if (formatVersion < 1) {
            throw new IllegalArgumentException("formatVersion must be >= 1, got " + formatVersion);
        }
        this.formatVersion = formatVersion;
        this.scope = Objects.requireNonNull(scope, "scope");
        if (scope != ConfigScope.GLOBAL && worldKey == null) {
            throw new IllegalArgumentException("Non-GLOBAL ConfigSnapshot requires a WorldKey");
        }
        this.worldKey = worldKey;
        this.namespace = requireNonBlank(namespace, "namespace");
        this.entries = copyEntries(entries);
    }

    public int formatVersion() {
        return formatVersion;
    }

    public ConfigScope scope() {
        return scope;
    }

    public Optional<WorldKey> worldKey() {
        return Optional.ofNullable(worldKey);
    }

    public String namespace() {
        return namespace;
    }

    public Map<String, String> entries() {
        return entries;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    private static Map<String, String> copyEntries(Map<String, String> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> copy = new LinkedHashMap<String, String>(input.size());
        for (Map.Entry<String, String> entry : input.entrySet()) {
            copy.put(
                Objects.requireNonNull(entry.getKey(), "entry key"),
                Objects.requireNonNull(entry.getValue(), "entry value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ConfigSnapshot)) {
            return false;
        }
        ConfigSnapshot other = (ConfigSnapshot) o;
        return formatVersion == other.formatVersion
            && scope == other.scope
            && Objects.equals(worldKey, other.worldKey)
            && namespace.equals(other.namespace)
            && entries.equals(other.entries);
    }

    @Override
    public int hashCode() {
        return Objects.hash(formatVersion, scope, worldKey, namespace, entries);
    }

    @Override
    public String toString() {
        return "ConfigSnapshot{scope=" + scope
            + ", namespace='" + namespace + "'"
            + ", formatVersion=" + formatVersion
            + ", entries=" + entries.size()
            + "}";
    }
}
