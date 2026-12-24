package com.gtnhflow.api.internal.permit;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.gtnhflow.api.publicapi.id.ResourceKey;

/**
 * Canonical resources of one atomic attempt. The runtime resolves aliases before construction.
 * A lock used only for exclusion does not imply a possible change to that resource.
 */
public final class AtomicResourceScope {

    private final Map<ResourceKey, ResourceKey> lockBindings;
    private final Set<ResourceKey> possibleEffects;

    /**
     * Each requested or protocol-required key maps directly to the final physical key locked at
     * G03. A key without aliases maps to itself. Effects use only final physical keys.
     */
    public AtomicResourceScope(Map<ResourceKey, ResourceKey> lockBindings, Set<ResourceKey> possibleEffects) {
        Map<ResourceKey, ResourceKey> bindings = new LinkedHashMap<>();
        Objects.requireNonNull(lockBindings, "lockBindings").forEach((key, physical) ->
            bindings.put(Objects.requireNonNull(key, "resource"), Objects.requireNonNull(physical, "physical")));
        if (bindings.isEmpty()) {
            throw new IllegalArgumentException("An atomic attempt requires a locked target");
        }
        Set<ResourceKey> locked = new LinkedHashSet<>(bindings.values());
        for (ResourceKey physical : locked) {
            if (!physical.equals(bindings.getOrDefault(physical, physical))) {
                throw new IllegalArgumentException("Lock bindings must resolve aliases in a single step");
            }
        }
        Set<ResourceKey> effects = new LinkedHashSet<>(Objects.requireNonNull(possibleEffects, "possibleEffects"));
        if (!locked.containsAll(effects)) {
            throw new IllegalArgumentException("Every possible effect must be covered by the lock group");
        }
        this.lockBindings = Collections.unmodifiableMap(bindings);
        this.possibleEffects = Collections.unmodifiableSet(effects);
    }

    public Map<ResourceKey, ResourceKey> lockBindings() {
        return lockBindings;
    }

    /** Keep these at risk on UNKNOWN until evidence excludes a change for an individual key. */
    public Set<ResourceKey> possibleEffects() {
        return possibleEffects;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof AtomicResourceScope)) {
            return false;
        }
        AtomicResourceScope scope = (AtomicResourceScope) other;
        return lockBindings.equals(scope.lockBindings) && possibleEffects.equals(scope.possibleEffects);
    }

    @Override
    public int hashCode() {
        return Objects.hash(lockBindings, possibleEffects);
    }
}
