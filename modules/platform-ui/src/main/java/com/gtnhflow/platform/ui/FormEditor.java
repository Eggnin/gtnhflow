package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.gtnhflow.api.publicapi.ui.UiForm;

/** Only client-local edits live here. A valid numeric value is copied into the next explicit command. */
final class FormEditor {
    private ConsoleSlots.Entry owner;
    private final Map<String, String> values = new LinkedHashMap<>();
    private String editing, query = "";
    private boolean replace;
    UiForm.Row highlighted;
    private List<UiForm.Row> results;
    private int checked;
    int listPage, textPage, treePage;
    boolean markedOnly;
    int alertIndex;

    void clear() {
        owner = null;
        values.clear();
        query = "";
        editing = null;
        results = null;
        highlighted = null;
        listPage = textPage = treePage = alertIndex = 0;
        markedOnly = false;
    }

    void bind(ConsoleSlots.Entry entry, UiForm form) {
        if (owner != null && entry.sameFrame(owner)) return;
        if (owner == null || !entry.sameMount(owner)) clear();
        if (owner != null && owner.panel.form().isPresent()
            && !owner.panel.form().get().caption().equals(form.caption())) resetSearch();
        if (!entry.panel.workspace().isPresent() || entry.panel.workspace().get().deficits().isEmpty()) markedOnly = false;
        alertIndex = 0;
        textPage = treePage = 0;
        results = null;
        values.clear();
        highlighted = null;
        boolean hasSelected = false;
        for (UiForm.Row row : form.rows()) {
            if (!row.selected) continue;
            if (hasSelected) { highlighted = null; break; }
            hasSelected = true;
            highlighted = row;
        }
        for (UiForm.Counter field : form.counters()) values.put(field.id, Long.toString(field.initial));
        owner = entry;
        blur();
    }

    List<UiForm.Row> filter(UiForm form, PanelCanvas canvas) {
        if (query.isEmpty()) return form.rows();
        if (results == null) { results = new ArrayList<>(); checked = 0; }
        // Localized item lookups can call mod code. Bound work per frame even on large catalogs.
        if (checked < form.rows().size()) {
            String needle = query.toLowerCase(Locale.ROOT);
            int end = (int) Math.min((long) checked + 128, form.rows().size());
            for (; checked < end; checked++) {
                UiForm.Row row = form.rows().get(checked);
                if ((row.title + " " + row.detail).toLowerCase(Locale.ROOT).contains(needle)
                    || row.icon().map(canvas::itemLabel).map(name -> name.toLowerCase(Locale.ROOT).contains(needle))
                        .orElse(false)) results.add(row);
            }
        }
        return results;
    }

    boolean filtering(UiForm form) { return !query.isEmpty() && checked < form.rows().size(); }

    boolean editing() { return editing != null; }
    boolean editing(String id) { return id.equals(editing); }
    String query() { return query; }
    String value(UiForm.Counter field) { return values.get(field.id); }
    void blur() { editing = null; }

    void focus(String id) {
        editing = id;
        replace = true;
    }

    void resetSearch() {
        query = "";
        results = null;
        listPage = 0;
        blur();
    }

    void type(char c, boolean backspace) {
        if (editing == null) return;
        boolean search = "search".equals(editing);
        String id = search ? "" : editing.substring(6);
        String text = search ? query : values.get(id);
        if (text == null) return;
        if (backspace) text = replace || text.isEmpty() ? "" : text.substring(0, text.length() - 1);
        else {
            if (search ? c < 32 || c == 127 || c == '\u00a7' || Character.isSurrogate(c) : c < '0' || c > '9') return;
            if (replace) text = "";
            if (text.length() >= (search ? 48 : 19)) return;
            text += c;
        }
        replace = false;
        if (search) {
            query = text;
            results = null;
            listPage = 0;
        } else values.put(id, text);
    }

    private long read(UiForm.Counter field) {
        try {
            return Long.parseLong(value(field));
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }

    boolean valid(UiForm.Counter field) { return field.accepts(read(field)); }

    void preset(UiForm.Counter field, long value) {
        if (field.accepts(value)) values.put(field.id, Long.toString(value));
        blur();
    }

    void adjust(UiForm.Counter field, int direction) {
        long old = read(field);
        if (!field.accepts(old)) old = field.initial;
        else if (direction < 0 && old - field.min >= field.step) old -= field.step;
        else if (direction > 0 && field.max - old >= field.step) old += field.step;
        values.put(field.id, Long.toString(old));
    }

    void applyEdit(Desk desk, PanelFrame frame) {
        blur();
        if (frame.entry != null) frame.entry.panel.workspace().flatMap(w -> w.editCommand())
            .ifPresent(id -> submit(desk, frame, id, true));
    }

    void submit(Desk desk, PanelFrame frame, String id, boolean primary) {
        UiForm form = frame.entry.panel.form().get();
        for (UiForm.Counter field : form.counters()) {
            if (valid(field)) continue;
            if (primary) {
                focus("field:" + field.id);
                desk.notice(field.label + "需在 " + field.min + " 至 " + field.max + " 之间，每次 " + field.step, true);
                return;
            }
            values.put(field.id, Long.toString(field.initial));
        }
        if (!desk.host.command(frame, id, values)) desk.notice("页面内容已变化，请重新选择", true);
    }
}
