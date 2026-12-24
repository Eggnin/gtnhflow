package com.gtnhflow.api.publicapi.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;

/** Immutable content and control snapshot for a mounted view. */
public final class UiPanelModel implements UiViewModel {

    static final UiPanelModel EMPTY = new UiPanelModel(
        AsyncRequestVersion.INITIAL, Collections.emptyList(), Collections.emptyMap());

    private final AsyncRequestVersion version;
    private final List<String> lines;
    private final Map<String, String> actions;
    private final UiLayout layout;
    private final UiForm form;
    private final UiWorkspace workspace;
    private final UiProgress progress;

    public static UiPanelModel status(AsyncRequestVersion version, UiProgress progress) {
        return new UiPanelModel(version, progress == null ? Collections.emptyList()
            : Collections.singletonList(progress.text), Collections.emptyMap(), UiLayout.empty(), null, null, progress);
    }

    public UiPanelModel(AsyncRequestVersion version, List<String> lines, Map<String, String> actions) {
        this(version, lines, actions, UiLayout.empty());
    }

    public UiPanelModel(AsyncRequestVersion version, List<String> lines, Map<String, String> actions, UiLayout layout) {
        this(version, lines, actions, layout, null);
    }

    public UiPanelModel(AsyncRequestVersion version, List<String> lines, Map<String, String> actions, UiLayout layout,
        UiForm form) {
        this(version, lines, actions, layout, form, null);
    }

    public UiPanelModel(AsyncRequestVersion version, List<String> lines, Map<String, String> actions, UiLayout layout,
        UiForm form, UiWorkspace workspace) {
        this(version, lines, actions, layout, form, workspace, null);
    }

    private UiPanelModel(AsyncRequestVersion version, List<String> lines, Map<String, String> actions, UiLayout layout,
        UiForm form, UiWorkspace workspace, UiProgress progress) {
        this.progress = progress;
        this.workspace = workspace;
        this.layout = Objects.requireNonNull(layout, "layout");
        this.form = form;
        if (form != null && !Collections.disjoint(form.rowIds(), layout.dropIds())) {
            throw new IllegalArgumentException("Choice and drop IDs must be distinct");
        }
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
            if (layout.dropIds().contains(id) || (form != null && form.rowIds().contains(id))
                || buttons.put(id, title) != null) {
                throw new IllegalArgumentException("Duplicate commandId: " + id);
            }
        }
        this.actions = Collections.unmodifiableMap(buttons);
        if (workspace != null) workspace.validate(Objects.requireNonNull(form), layout, this.actions);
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

    public UiLayout layout() { return layout; }
    public Optional<UiForm> form() { return Optional.ofNullable(form); }
    public Optional<UiWorkspace> workspace() { return Optional.ofNullable(workspace); }
    public Optional<UiProgress> progress() { return Optional.ofNullable(progress); }

    /** Pixel position depends on iteration order even though Map.equals does not. */
    public boolean sameFrame(UiPanelModel other) {
        return this == other || other != null && version.equals(other.version) && lines.equals(other.lines)
            && layout.equals(other.layout) && Objects.equals(form, other.form) && Objects.equals(workspace, other.workspace)
            && Objects.equals(progress, other.progress) && actions.equals(other.actions)
            && new ArrayList<>(actions.keySet()).equals(new ArrayList<>(other.actions.keySet()));
    }

    private static String requireNonBlank(String value, String name) {
        String trimmed = Objects.requireNonNull(value, name).trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }
}
