package com.gtnhflow.platform.ui;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.id.TargetRef;

/**
 * Trusted, client-local actions attached by the composition root. These are deliberately absent
 * from the plugin registry, panel model and plugin dispatcher. Only a fresh player gesture can
 * open a confirmation for a specific target instance.
 */
public final class PlayerTool {
    final String id, label, description;
    private final Supplier<Optional<TargetRef>> target;
    private final Function<TargetRef, String> action;

    public PlayerTool(String id, String label, String description, Supplier<Optional<TargetRef>> target,
        Function<TargetRef, String> action) {
        this.id = Objects.requireNonNull(id);
        this.label = Objects.requireNonNull(label);
        this.description = Objects.requireNonNull(description);
        this.target = Objects.requireNonNull(target);
        this.action = Objects.requireNonNull(action);
    }

    Optional<TargetRef> target() { return target.get(); }

    String confirm(TargetRef expected) {
        if (!target().filter(expected::equals).isPresent()) return "目标已变化，请重新选择";
        return action.apply(expected);
    }
}
