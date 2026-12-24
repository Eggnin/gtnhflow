package com.gtnhflow.platform.runtime;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;

/**
 * Pure-Java versioned, scoped configuration service implementing {@link ConfigService}
 * (specs/platform-core.md §1 & §4, R03).
 *
 * <p>Strictly isolates {@link ConfigScope#GLOBAL}, {@link ConfigScope#WORLD_PROFILE}, and
 * {@link ConfigScope#PLUGIN_PROFILE} by {@link WorldKey} and namespace, and NEVER deletes plugin
 * profiles when a plugin is unregistered. An optional {@link PersistencePort} may be injected by
 * {@code app-bootstrap} for asynchronous atomic disk storage without introducing IO into
 * {@code platform-runtime}.
 */
public final class ScopedConfigService implements ConfigService {

    public static final int DEFAULT_FORMAT_VERSION = 1;

    /**
     * Pure-Java persistence callback injected externally if disk backing is desired.
     */
    public interface PersistencePort {

        ConfigSnapshot load(ConfigScope scope, WorldKey worldKey, String namespace);

        void saveAtomic(ConfigSnapshot snapshot);
    }

    private final PersistencePort persistencePort;
    private final Map<ProfileKey, ConfigSnapshot> store = new LinkedHashMap<ProfileKey, ConfigSnapshot>();
    private final Map<String, Integer> formatVersions = new LinkedHashMap<String, Integer>();

    public ScopedConfigService() {
        this(null);
    }

    public ScopedConfigService(PersistencePort persistencePort) {
        this.persistencePort = persistencePort;
    }

    public void registerFormatVersion(String namespace, int version) {
        String cleanNamespace = requireNonBlank(namespace, "namespace");
        if (version < 1) {
            throw new IllegalArgumentException("formatVersion must be >= 1, got " + version);
        }
        formatVersions.put(cleanNamespace, Integer.valueOf(version));
    }

    @Override
    public ConfigSnapshot read(ConfigScope scope, WorldKey worldKey, String namespace) {
        Objects.requireNonNull(scope, "scope");
        String cleanNamespace = requireNonBlank(namespace, "namespace");
        WorldKey effectiveWorldKey = scope == ConfigScope.GLOBAL ? null : requireWorldKey(worldKey);
        ProfileKey key = new ProfileKey(scope, effectiveWorldKey, cleanNamespace);

        ConfigSnapshot cached = store.get(key);
        if (cached != null) {
            return cached;
        }
        if (persistencePort != null) {
            ConfigSnapshot loaded = persistencePort.load(scope, effectiveWorldKey, cleanNamespace);
            if (loaded != null) {
                store.put(key, loaded);
                return loaded;
            }
        }
        return new ConfigSnapshot(
            currentFormatVersion(cleanNamespace),
            scope,
            effectiveWorldKey,
            cleanNamespace,
            Collections.<String, String>emptyMap());
    }

    @Override
    public void write(ConfigSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        WorldKey effectiveWorldKey = snapshot.scope() == ConfigScope.GLOBAL
            ? null
            : snapshot.worldKey().orElseThrow(
                () -> new IllegalArgumentException("Non-GLOBAL ConfigSnapshot requires a WorldKey"));
        ProfileKey key = new ProfileKey(snapshot.scope(), effectiveWorldKey, snapshot.namespace());
        store.put(key, snapshot);
        if (persistencePort != null) {
            persistencePort.saveAtomic(snapshot);
        }
    }

    @Override
    public int currentFormatVersion(String namespace) {
        String cleanNamespace = requireNonBlank(namespace, "namespace");
        Integer version = formatVersions.get(cleanNamespace);
        return version == null ? DEFAULT_FORMAT_VERSION : version.intValue();
    }

    public boolean hasStoredProfile(ConfigScope scope, WorldKey worldKey, String namespace) {
        Objects.requireNonNull(scope, "scope");
        String cleanNamespace = requireNonBlank(namespace, "namespace");
        WorldKey effectiveWorldKey = scope == ConfigScope.GLOBAL ? null : requireWorldKey(worldKey);
        return store.containsKey(new ProfileKey(scope, effectiveWorldKey, cleanNamespace));
    }

    private static WorldKey requireWorldKey(WorldKey worldKey) {
        if (worldKey == null) {
            throw new IllegalArgumentException("Non-GLOBAL config scope requires a WorldKey");
        }
        return worldKey;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    private static final class ProfileKey {

        private final ConfigScope scope;
        private final WorldKey worldKey;
        private final String namespace;

        private ProfileKey(ConfigScope scope, WorldKey worldKey, String namespace) {
            this.scope = scope;
            this.worldKey = worldKey;
            this.namespace = namespace;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof ProfileKey)) {
                return false;
            }
            ProfileKey other = (ProfileKey) o;
            return scope == other.scope
                && Objects.equals(worldKey, other.worldKey)
                && namespace.equals(other.namespace);
        }

        @Override
        public int hashCode() {
            return Objects.hash(scope, worldKey, namespace);
        }
    }
}
