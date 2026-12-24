package com.gtnhflow.platform.perception;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Deeply immutable set of spatial authorization rules (specs/platform-perception.md §3.3).
 */
public final class SpatialAccessPolicy {

    private final List<SpatialAccessRule> rules;
    private final boolean parseDegradedFailClosed;
    private final String policyErrorDetail;

    public SpatialAccessPolicy(List<SpatialAccessRule> rules) {
        this(rules, false, "");
    }

    public SpatialAccessPolicy(
        List<SpatialAccessRule> rules,
        boolean parseDegradedFailClosed,
        String policyErrorDetail) {
        if (rules == null || rules.isEmpty()) {
            this.rules = Collections.emptyList();
        } else {
            List<SpatialAccessRule> copy = new ArrayList<SpatialAccessRule>(rules.size());
            for (SpatialAccessRule rule : rules) {
                copy.add(Objects.requireNonNull(rule, "rules element"));
            }
            this.rules = Collections.unmodifiableList(copy);
        }
        this.parseDegradedFailClosed = parseDegradedFailClosed;
        this.policyErrorDetail = policyErrorDetail == null ? "" : policyErrorDetail;
    }

    public static SpatialAccessPolicy empty() {
        return new SpatialAccessPolicy(Collections.<SpatialAccessRule>emptyList(), false, "");
    }

    public static SpatialAccessPolicy failClosed(String detail) {
        return new SpatialAccessPolicy(Collections.<SpatialAccessRule>emptyList(), true, detail);
    }

    public List<SpatialAccessRule> rules() {
        return rules;
    }

    public boolean isParseDegradedFailClosed() {
        return parseDegradedFailClosed;
    }

    public String policyErrorDetail() {
        return policyErrorDetail;
    }
}
