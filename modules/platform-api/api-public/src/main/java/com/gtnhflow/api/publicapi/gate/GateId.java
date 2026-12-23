package com.gtnhflow.api.publicapi.gate;

/**
 * Fixed ordered stages of the unified gate pipeline G01-G07 (specs/platform-core.md §3).
 */
public enum GateId {
    G01("session_generation_and_stop"),
    G02("diagnostics_registry_whitelist_and_access"),
    G03("resource_locks_and_unresolved_restrictions"),
    G04("world_evidence_freshness_and_validity"),
    G05("plugin_read_only_rules"),
    G06("physical_feasibility_or_probe_quota"),
    G07("main_thread_final_check_and_permit_issue");

    private final String stageKey;

    GateId(String stageKey) {
        this.stageKey = stageKey;
    }

    public String stageKey() {
        return stageKey;
    }
}
