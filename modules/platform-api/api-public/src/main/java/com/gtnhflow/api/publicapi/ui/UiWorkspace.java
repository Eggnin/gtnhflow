package com.gtnhflow.api.publicapi.ui;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** A picker, activity strip, linked diagram and inspector presented together. No executable callbacks. */
public final class UiWorkspace {
    public final String activityTitle, diagramTitle, alertsTitle, filterLabel;
    public final int toolCount;
    public final long suggestedMax;
    private final String editCommand;
    private final Map<Integer, Long> deficits;
    private final Map<String, String> facts;

    /** Keys in deficits refer to diagram nodes, never game slots. The first toolCount buttons belong to the picker. */
    public UiWorkspace(String activityTitle, String diagramTitle, String alertsTitle, String filterLabel,
        int toolCount, String editCommand, long suggestedMax, Map<Integer, Long> deficits, Map<String, String> facts) {
        this.activityTitle = Objects.requireNonNull(activityTitle);
        this.diagramTitle = Objects.requireNonNull(diagramTitle);
        this.alertsTitle = Objects.requireNonNull(alertsTitle);
        this.filterLabel = Objects.requireNonNull(filterLabel);
        if (toolCount < 0 || suggestedMax < 0 || editCommand != null && editCommand.trim().isEmpty()) {
            throw new IllegalArgumentException("Invalid workspace controls");
        }
        this.toolCount = toolCount;
        this.editCommand = editCommand;
        this.suggestedMax = suggestedMax;
        this.deficits = Collections.unmodifiableMap(new LinkedHashMap<>(deficits));
        this.facts = Collections.unmodifiableMap(new LinkedHashMap<>(facts));
        this.facts.forEach((k, v) -> { Objects.requireNonNull(k); Objects.requireNonNull(v); });
        this.deficits.forEach((index, value) -> {
            if (index < 0 || value <= 0) throw new IllegalArgumentException("Invalid diagram indicator");
        });
    }

    public Optional<String> editCommand() { return Optional.ofNullable(editCommand); }
    public Map<Integer, Long> deficits() { return deficits; }
    public Map<String, String> facts() { return facts; }

    void validate(UiForm form, UiLayout layout, Map<String, String> actions) {
        if (!layout.isTree() || layout.cells().isEmpty() || toolCount > actions.size()
            || form.counters().size() > 1 || editCommand != null && (form.counters().isEmpty()
                || layout.dropIds().contains(editCommand) || actions.containsKey(editCommand)
                || form.rowIds().contains(editCommand))) {
            throw new IllegalArgumentException("Invalid workspace declaration");
        }
        deficits.forEach((index, value) -> {
            if (index >= layout.cells().size() || !layout.cells().get(index).slot().isPresent()
                || layout.cells().get(index).slot().get().count() < value) {
                throw new IllegalArgumentException("Indicator exceeds displayed quantity");
            }
        });
    }

    @Override public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof UiWorkspace)) return false;
        UiWorkspace other = (UiWorkspace) obj;
        return activityTitle.equals(other.activityTitle) && diagramTitle.equals(other.diagramTitle)
            && alertsTitle.equals(other.alertsTitle) && filterLabel.equals(other.filterLabel)
            && toolCount == other.toolCount && suggestedMax == other.suggestedMax
            && Objects.equals(editCommand, other.editCommand)
            && new java.util.ArrayList<>(deficits.entrySet()).equals(new java.util.ArrayList<>(other.deficits.entrySet()))
            && new java.util.ArrayList<>(facts.entrySet()).equals(new java.util.ArrayList<>(other.facts.entrySet()));
    }

    @Override public int hashCode() {
        return Objects.hash(activityTitle, diagramTitle, alertsTitle, filterLabel, toolCount, suggestedMax, editCommand,
            deficits, facts);
    }
}
