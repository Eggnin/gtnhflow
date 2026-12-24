package com.gtnhflow.api.publicapi.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;

/** Immutable text and button snapshot for a mounted view. */
public final class UiPanelModel implements UiViewModel {

    static final UiPanelModel EMPTY = new UiPanelModel(
        AsyncRequestVersion.INITIAL, Collections.emptyList(), Collections.emptyMap());

    private final AsyncRequestVersion version;
    private final List<String> lines;
    private final Map<String, String> actions;

    public UiPanelModel(AsyncRequestVersion version, List<String> lines, Map<String, String> actions) {
        this.version = Objects.requireNonNull(version, "version");
        List<String> text = new ArrayList<>(Objects.requireNonNull(lines, "lines"));
        for (String line : text) {
            Objects.requireNonNull(line, "line");
        }
        this.lines = Collections.unmodifiableList(text);

        Map<String, String> buttons = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : Objects.requireNonNull(actions, "actions").entrySet()) {
            String id = requireNonBlank(entry.getKey(), "commandId");
            String title = requireNonBlank(entry.getValue(), "title");
            if (buttons.put(id, title) != null) {
                throw new IllegalArgumentException("Duplicate commandId: " + id);
            }
        }
        this.actions = Collections.unmodifiableMap(buttons);
    }

    @Override
    public AsyncRequestVersion version() {
        return version;
    }

    public List<String> lines() {
        return lines;
    }

    /** Command IDs mapped to visible button titles in the supplied map's iteration order. */
    public Map<String, String> actions() {
        return actions;
    }

    private static String requireNonBlank(String value, String name) {
        String trimmed = Objects.requireNonNull(value, name).trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }
}
