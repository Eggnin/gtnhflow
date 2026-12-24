package com.gtnhflow.platform.runtime;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionRequest;

/**
 * Action registration, unverifiable batch-action guard, and plugin whitelist policy evaluated at
 * gate G02 (specs/platform-core.md §3, A04).
 */
public final class ActionSupportPolicy {

    /**
     * Pure read-only whitelist predicate registered for a plugin at G02.
     */
    public interface PluginWhitelistPredicate {

        Optional<String> rejectionReason(ActionRequest request);
    }

    private final Set<ActionKind> supportedActions;
    private final Map<ActionKind, Set<AccessCapability>> capabilities = new EnumMap<>(ActionKind.class);
    private final Map<String, PluginWhitelistPredicate> pluginWhitelists =
        new LinkedHashMap<String, PluginWhitelistPredicate>();

    public ActionSupportPolicy() {
        capabilities.put(ActionKind.OPEN_CONTAINER, EnumSet.of(AccessCapability.OPEN));
        capabilities.put(ActionKind.CLOSE_CONTAINER, EnumSet.of(AccessCapability.OPEN));
        capabilities.put(ActionKind.CONTAINER_CLICK, EnumSet.of(AccessCapability.EXTRACT, AccessCapability.INSERT));
        capabilities.put(ActionKind.ATOMIC_TRANSFER, EnumSet.of(AccessCapability.EXTRACT, AccessCapability.INSERT));
        capabilities.put(ActionKind.ACTIVE_PROBE, EnumSet.of(AccessCapability.VIEW));
        capabilities.put(ActionKind.MOVE_TO_TARGET, EnumSet.of(AccessCapability.VIEW));
        capabilities.put(ActionKind.LOOK_AT_TARGET, EnumSet.of(AccessCapability.VIEW));
        capabilities.put(ActionKind.CONTINUOUS_INTERACT, EnumSet.of(AccessCapability.INTERACT));
        capabilities.put(ActionKind.RIGHT_CLICK_BLOCK, EnumSet.of(AccessCapability.INTERACT));
        capabilities.put(ActionKind.PLACE_BLOCK, EnumSet.of(AccessCapability.INTERACT));
        capabilities.put(ActionKind.SELECT_HOTBAR_SLOT, EnumSet.of(AccessCapability.SELECT_HOTBAR));
        this.supportedActions = EnumSet.copyOf(capabilities.keySet());
    }

    boolean matchesCapability(ActionRequest request) {
        Set<AccessCapability> allowed = capabilities.get(request.actionKind());
        return allowed != null && allowed.contains(request.requiredCapability());
    }

    public void setActionSupported(ActionKind kind, boolean supported) {
        Objects.requireNonNull(kind, "kind");
        if (supported) {
            supportedActions.add(kind);
        } else {
            supportedActions.remove(kind);
        }
    }

    public boolean isActionSupported(ActionKind kind) {
        return supportedActions.contains(kind);
    }

    public void registerPluginWhitelist(String pluginId, PluginWhitelistPredicate predicate) {
        Objects.requireNonNull(pluginId, "pluginId");
        Objects.requireNonNull(predicate, "predicate");
        pluginWhitelists.put(pluginId.trim(), predicate);
    }

    public void unregisterPluginWhitelist(String pluginId) {
        if (pluginId != null) {
            pluginWhitelists.remove(pluginId.trim());
        }
    }

    /**
     * Checks whether a request violates the single-verifiable-operation rule (e.g., unverifiable
     * batch container click submitted to G02 in A04).
     */
    public Optional<String> checkVerifiableActionContract(ActionRequest request) {
        Objects.requireNonNull(request, "request");
        Map<String, String> params = request.parameters();

        if ("true".equalsIgnoreCase(params.get("unverifiable"))
            || "true".equalsIgnoreCase(params.get("batchClick"))
            || "true".equalsIgnoreCase(params.get("batch"))) {
            return Optional.of("UNVERIFIABLE_BATCH_ACTION");
        }

        String clickCountRaw = params.get("clickCount");
        if (clickCountRaw != null) {
            try {
                int count = Integer.parseInt(clickCountRaw.trim());
                if (count > 1 || count < 1) {
                    return Optional.of("UNVERIFIABLE_BATCH_ACTION");
                }
            } catch (NumberFormatException ex) {
                return Optional.of("INVALID_ACTION_PARAMETER");
            }
        }

        return Optional.empty();
    }

    public Optional<String> checkPluginWhitelist(ActionRequest request) {
        Objects.requireNonNull(request, "request");
        PluginWhitelistPredicate predicate = pluginWhitelists.get(request.pluginId());
        if (predicate == null) {
            return Optional.of("WHITELIST_MISSING");
        }
        Optional<String> reason = Objects.requireNonNull(predicate.rejectionReason(request), "Null whitelist decision");
        if (reason.isPresent() && reason.get().trim().isEmpty()) {
            throw new IllegalStateException("Blank whitelist rejection reason");
        }
        return reason;
    }
}
