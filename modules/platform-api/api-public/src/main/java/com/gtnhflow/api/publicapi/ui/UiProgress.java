package com.gtnhflow.api.publicapi.ui;

import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.ItemKey;

/** Measured progress for one task only. A projection is never a receipt. */
public final class UiProgress {
    public final TaskId task;
    public final long received, expected;
    public final String text;
    private final ItemKey icon;

    public UiProgress(TaskId task, ItemKey icon, long received, long expected, String text) {
        this.task = Objects.requireNonNull(task);
        this.icon = icon;
        if (received < 0 || expected <= 0) throw new IllegalArgumentException("Invalid progress");
        this.received = received;
        this.expected = expected;
        this.text = Objects.requireNonNull(text);
    }

    public Optional<ItemKey> icon() { return Optional.ofNullable(icon); }

    @Override public boolean equals(Object other) {
        if (!(other instanceof UiProgress)) return false;
        UiProgress that = (UiProgress) other;
        return received == that.received && expected == that.expected && task.equals(that.task)
            && text.equals(that.text) && Objects.equals(icon, that.icon);
    }

    @Override public int hashCode() { return Objects.hash(task, icon, received, expected, text); }
}
