package com.gtnhflow.api.publicapi.ui;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable user command emitted by UI pages/controls instead of invoking execution ports directly
 * (ARCHITECTURE_RULES.md §2.3 & §5.1).
 */
public final class UiCommand {

    private final UiEntryKey sourceEntry;
    private final String commandId;
    private final Map<String, String> arguments;
    private final long issuedAtMonotonicNanos;

    public UiCommand(
        UiEntryKey sourceEntry,
        String commandId,
        Map<String, String> arguments,
        long issuedAtMonotonicNanos) {
        this.sourceEntry = Objects.requireNonNull(sourceEntry, "sourceEntry");
        this.commandId = requireNonBlank(commandId, "commandId");
        this.arguments = copyArgs(arguments);
        this.issuedAtMonotonicNanos = issuedAtMonotonicNanos;
    }

    public UiEntryKey sourceEntry() {
        return sourceEntry;
    }

    public String commandId() {
        return commandId;
    }

    public Map<String, String> arguments() {
        return arguments;
    }

    public long issuedAtMonotonicNanos() {
        return issuedAtMonotonicNanos;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    private static Map<String, String> copyArgs(Map<String, String> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> copy = new LinkedHashMap<String, String>(input.size());
        for (Map.Entry<String, String> entry : input.entrySet()) {
            copy.put(
                Objects.requireNonNull(entry.getKey(), "argument key"),
                Objects.requireNonNull(entry.getValue(), "argument value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof UiCommand)) {
            return false;
        }
        UiCommand other = (UiCommand) o;
        return issuedAtMonotonicNanos == other.issuedAtMonotonicNanos
            && sourceEntry.equals(other.sourceEntry)
            && commandId.equals(other.commandId)
            && arguments.equals(other.arguments);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sourceEntry, commandId, arguments, issuedAtMonotonicNanos);
    }

    @Override
    public String toString() {
        return "UiCommand{source=" + sourceEntry + ", commandId='" + commandId + "'}";
    }
}
