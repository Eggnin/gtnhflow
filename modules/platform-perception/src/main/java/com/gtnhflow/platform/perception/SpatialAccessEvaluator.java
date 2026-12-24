package com.gtnhflow.platform.perception;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.SpatialAccessDecision;

/**
 * Granular spatial authorization evaluator (specs/platform-perception.md §3.3, P03).
 *
 * <p>Enforces:
 * <ol>
 *   <li>Fail-closed on corrupt/degraded policy.</li>
 *   <li>Every block in a physical container's footprint (e.g. BOTH halves of a double chest) must
 *       be authorized; a half-protected double chest is rejected as a whole.</li>
 *   <li>Explicit DENY always wins over ALLOW.</li>
 *   <li>Default-DENY when no matching ALLOW rule grants access.</li>
 *   <li>Overlapping ALLOW rules intersect to the minimal common capability set.</li>
 *   <li>Authorizing a single terminal/entry never spreads to other endpoints on a shared network.</li>
 * </ol>
 */
public final class SpatialAccessEvaluator {

    private final PhysicalContainerResolver containerResolver;

    public SpatialAccessEvaluator(PhysicalContainerResolver containerResolver) {
        this.containerResolver = Objects.requireNonNull(containerResolver, "containerResolver");
    }

    public SpatialAccessDecision evaluate(
        SpatialAccessPolicy policy,
        TargetRef targetRef,
        AccessCapability capability) {
        return evaluate(policy, targetRef, capability, pos -> false);
    }

    SpatialAccessDecision evaluate(SpatialAccessPolicy policy, TargetRef targetRef, AccessCapability capability,
        java.util.function.Predicate<BlockPos3> temporaryView) {
        Objects.requireNonNull(targetRef, "targetRef");
        Objects.requireNonNull(capability, "capability");

        if (policy == null) {
            return new SpatialAccessDecision(capability, false, "DEFAULT_DENY", "no-policy");
        }
        if (policy.isParseDegradedFailClosed()) {
            return new SpatialAccessDecision(
                capability,
                false,
                "POLICY_PARSE_ERROR",
                policy.policyErrorDetail().isEmpty() ? "policy-corrupt" : policy.policyErrorDetail());
        }

        DimensionId dim = targetRef.dimensionId();
        String endpointId = targetRef.endpointId().orElse(null);
        List<BlockPos3> footprint = containerResolver.physicalFootprint(dim, targetRef.position());
        if (footprint.isEmpty()) {
            return new SpatialAccessDecision(capability, false, "FOOTPRINT_UNKNOWN", "physical-boundary");
        }
        boolean multiBlockFootprint = footprint.size() > 1;

        List<String> grantingSources = new ArrayList<String>();
        for (BlockPos3 cell : footprint) {
            SpatialAccessDecision cellDecision = evaluateSingleBlock(
                policy,
                dim,
                cell,
                endpointId,
                capability);
            if ("DEFAULT_DENY".equals(cellDecision.reasonCode()) && temporaryView.test(cell)) {
                grantingSources.add(capability == AccessCapability.VIEW ? "session-view" : "session-withdrawal");
                continue;
            }
            if (!cellDecision.allowed()) {
                if (multiBlockFootprint && !cell.equals(targetRef.position())) {
                    return new SpatialAccessDecision(
                        capability,
                        false,
                        "DOUBLE_CHEST_HALF_DENIED:" + cellDecision.reasonCode(),
                        cellDecision.ruleSource() + "@partner=" + cell);
                }
                return cellDecision;
            }
            grantingSources.add(cellDecision.ruleSource());
        }

        return new SpatialAccessDecision(
            capability,
            true,
            "AUTHORIZED",
            joinDistinct(grantingSources));
    }

    SpatialAccessDecision evaluateHeld(SpatialAccessPolicy policy, DimensionId dim, BlockPos3 position,
        AccessCapability capability) {
        if (position == null || policy == null || policy.isParseDegradedFailClosed()) {
            return new SpatialAccessDecision(capability, false, "POLICY_OR_POSITION_UNKNOWN", "held");
        }
        SpatialAccessDecision decision = evaluateSingleBlock(policy, dim, position, "held", capability);
        return "DEFAULT_DENY".equals(decision.reasonCode())
            ? new SpatialAccessDecision(capability, true, "AUTHORIZED", "held") : decision;
    }

    private SpatialAccessDecision evaluateSingleBlock(
        SpatialAccessPolicy policy,
        DimensionId dim,
        BlockPos3 pos,
        String endpointId,
        AccessCapability capability) {
        List<SpatialAccessRule> allowRules = new ArrayList<SpatialAccessRule>();

        for (SpatialAccessRule rule : policy.rules()) {
            if (!rule.matches(dim, pos, endpointId)) {
                continue;
            }
            if (rule.effect() == SpatialAccessRule.RuleEffect.DENY) {
                if (rule.capabilities().contains(capability)) {
                    return new SpatialAccessDecision(
                        capability,
                        false,
                        "EXPLICIT_DENY",
                        rule.ruleId());
                }
            } else {
                allowRules.add(rule);
            }
        }

        if (allowRules.isEmpty()) {
            return new SpatialAccessDecision(capability, false, "DEFAULT_DENY", "default-deny");
        }

        // Overlapping ALLOW rules take the minimal intersection of capabilities.
        EnumSet<AccessCapability> intersection = EnumSet.allOf(AccessCapability.class);
        List<String> matchedAllowIds = new ArrayList<String>(allowRules.size());
        String restrictingRuleId = null;

        for (SpatialAccessRule allow : allowRules) {
            matchedAllowIds.add(allow.ruleId());
            Set<AccessCapability> ruleCaps = allow.capabilities();
            if (!ruleCaps.contains(capability) && restrictingRuleId == null) {
                restrictingRuleId = allow.ruleId();
            }
            intersection.retainAll(ruleCaps);
        }

        if (!intersection.contains(capability)) {
            String reason = allowRules.size() > 1 ? "OVERLAP_INTERSECTION_DENIED" : "CAPABILITY_NOT_GRANTED";
            return new SpatialAccessDecision(
                capability,
                false,
                reason,
                restrictingRuleId != null ? restrictingRuleId : joinDistinct(matchedAllowIds));
        }

        return new SpatialAccessDecision(
            capability,
            true,
            "AUTHORIZED",
            joinDistinct(matchedAllowIds));
    }

    private static String joinDistinct(List<String> items) {
        StringBuilder sb = new StringBuilder();
        List<String> seen = new ArrayList<String>(items.size());
        for (String item : items) {
            if (item == null || item.isEmpty() || seen.contains(item)) {
                continue;
            }
            seen.add(item);
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(item);
        }
        return sb.toString();
    }
}
