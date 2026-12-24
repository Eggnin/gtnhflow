package com.gtnhflow.api.publicapi.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.model.ItemKey;

/** An optional, immutable picker and numeric inputs. Identifiers are local to this panel revision. */
public final class UiForm {
    private final String caption, emptyHint, detailTitle;
    private final List<Row> rows;
    private final List<Counter> counters;
    private final Set<String> rowIds;
    private final boolean confirmation;

    public UiForm(String caption, String emptyHint, String detailTitle, List<Row> rows, List<Counter> counters) {
        this(caption, emptyHint, detailTitle, rows, counters, false);
    }

    public UiForm(String caption, String emptyHint, String detailTitle, List<Row> rows, List<Counter> counters,
        boolean confirmation) {
        this.confirmation = confirmation;
        this.caption = required(caption);
        this.emptyHint = required(emptyHint);
        this.detailTitle = required(detailTitle);
        this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
        this.counters = Collections.unmodifiableList(new ArrayList<>(counters));
        Set<String> ids = new HashSet<>();
        for (Row row : this.rows) {
            if (!ids.add(row.commandId)) throw new IllegalArgumentException("Duplicate row");
        }
        rowIds = Collections.unmodifiableSet(ids);
        Set<String> fields = new HashSet<>();
        for (Counter counter : this.counters) {
            if (!fields.add(counter.id)) throw new IllegalArgumentException("Duplicate counter");
        }
    }

    public String caption() { return caption; }
    public String emptyHint() { return emptyHint; }
    public String detailTitle() { return detailTitle; }
    public List<Row> rows() { return rows; }
    public List<Counter> counters() { return counters; }
    public Set<String> rowIds() { return rowIds; }
    /** The last action confirms the displayed details. Show all pages before enabling it. */
    public boolean confirmation() { return confirmation; }

    /** A row represents an explicit choice, never a live game slot. */
    public static final class Row {
        public final String commandId, title, detail, value;
        public final boolean selected;
        private final ItemKey icon;

        public Row(String commandId, String title, String detail, String value, ItemKey icon, boolean selected) {
            this.commandId = required(commandId);
            this.title = required(title);
            this.detail = Objects.requireNonNull(detail);
            this.value = Objects.requireNonNull(value);
            this.icon = icon;
            this.selected = selected;
        }

        public Optional<ItemKey> icon() { return Optional.ofNullable(icon); }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Row)) return false;
            Row row = (Row) other;
            return selected == row.selected && commandId.equals(row.commandId) && title.equals(row.title)
                && detail.equals(row.detail) && value.equals(row.value) && Objects.equals(icon, row.icon);
        }

        @Override public int hashCode() { return Objects.hash(commandId, title, detail, value, icon, selected); }
    }

    public static final class Counter {
        public final String id, label;
        public final long initial, min, max, step;

        public Counter(String id, String label, long initial, long min, long max, long step) {
            this.id = required(id);
            this.label = required(label);
            if (min < 0 || min > initial || initial > max || step <= 0 || (initial - min) % step != 0) {
                throw new IllegalArgumentException("Invalid counter bounds");
            }
            this.initial = initial;
            this.min = min;
            this.max = max;
            this.step = step;
        }

        public boolean accepts(long value) { return value >= min && value <= max && (value - min) % step == 0; }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Counter)) return false;
            Counter field = (Counter) other;
            return id.equals(field.id) && label.equals(field.label) && initial == field.initial
                && min == field.min && max == field.max && step == field.step;
        }

        @Override public int hashCode() { return Objects.hash(id, label, initial, min, max, step); }
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof UiForm)) return false;
        UiForm form = (UiForm) other;
        return caption.equals(form.caption) && emptyHint.equals(form.emptyHint) && detailTitle.equals(form.detailTitle)
            && rows.equals(form.rows) && counters.equals(form.counters) && confirmation == form.confirmation;
    }

    @Override public int hashCode() { return Objects.hash(caption, emptyHint, detailTitle, rows, counters, confirmation); }

    private static String required(String value) {
        String text = Objects.requireNonNull(value).trim();
        if (text.isEmpty()) throw new IllegalArgumentException("Blank form identifier or label");
        return text;
    }
}
