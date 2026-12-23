package com.gtnhflow.api.publicapi.gate;

/**
 * Pure read-only rule contributed by a plugin to stage G05 (specs/platform-core.md §3).
 *
 * <p>Implementations MUST be side-effect-free, MUST NOT acquire locks or dispatch probes, and may
 * only tighten constraints (never override earlier G01-G04 rejections).
 */
public interface GateCheck {

    String pluginId();

    String ruleId();

    GateDecision evaluate(GateCheckContext context);
}
