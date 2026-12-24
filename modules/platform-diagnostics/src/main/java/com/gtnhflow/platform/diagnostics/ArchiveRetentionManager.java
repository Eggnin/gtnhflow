package com.gtnhflow.platform.diagnostics;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Enforces the two-tier rolling archive budget (default: last 20 completed tasks, 100 MB total)
 * while strictly protecting active, exporting, and unresolved-fault/incomplete archive directories
 * (specs/platform-diagnostics.md §1, D03).
 */
final class ArchiveRetentionManager {

    static final String STATUS_FILE_NAME = "archive-status.json";

    private final DiagnosticsConfig config;
    private final DiagnosticsFileSystem fileSystem;
    private final DiagnosticsJsonCodec codec;

    ArchiveRetentionManager(
        DiagnosticsConfig config,
        DiagnosticsFileSystem fileSystem,
        DiagnosticsJsonCodec codec) {
        this.config = config;
        this.fileSystem = fileSystem;
        this.codec = codec;
    }

    void enforceRetention(Set<Path> protectedDirectories) throws IOException {
        Path sessionsRoot = config.rootDirectory().resolve("sessions");
        Path worldSessionsRoot = config.rootDirectory().resolve("world-sessions");

        List<ArchiveEntry> taskArchives = scanArchives(sessionsRoot, true, protectedDirectories);
        List<ArchiveEntry> worldArchives = scanArchives(worldSessionsRoot, false, protectedDirectories);

        Comparator<ArchiveEntry> oldestFirst = new Comparator<ArchiveEntry>() {

            @Override
            public int compare(ArchiveEntry a, ArchiveEntry b) {
                int cmp = Long.compare(a.sortTimestampMillis, b.sortTimestampMillis);
                if (cmp != 0) {
                    return cmp;
                }
                return a.directory.getFileName().toString().compareTo(b.directory.getFileName().toString());
            }
        };

        Collections.sort(taskArchives, oldestFirst);
        Collections.sort(worldArchives, oldestFirst);

        // 1. Count-based cap on completed, non-protected task archives (default 20)
        List<ArchiveEntry> completedDeletableTasks = new ArrayList<ArchiveEntry>();
        for (ArchiveEntry entry : taskArchives) {
            if (!entry.protectedDir && entry.completed) {
                completedDeletableTasks.add(entry);
            }
        }
        int excessTasks = completedDeletableTasks.size() - config.maxCompletedTaskArchives();
        for (int i = 0; i < excessTasks; i++) {
            ArchiveEntry victim = completedDeletableTasks.get(i);
            fileSystem.deleteRecursively(victim.directory);
            victim.deleted = true;
        }

        // 2. Total byte-budget cap (default 100 MB), always pruning oldest completed archives first
        long totalBytes = 0L;
        List<ArchiveEntry> allDeletable = new ArrayList<ArchiveEntry>();
        for (ArchiveEntry entry : taskArchives) {
            if (!entry.deleted) {
                totalBytes += entry.sizeBytes;
                if (!entry.protectedDir && entry.completed) {
                    allDeletable.add(entry);
                }
            }
        }
        for (ArchiveEntry entry : worldArchives) {
            totalBytes += entry.sizeBytes;
            if (!entry.protectedDir && entry.completed) {
                allDeletable.add(entry);
            }
        }

        if (totalBytes <= config.maxTotalArchiveBytes()) {
            return;
        }

        Collections.sort(allDeletable, oldestFirst);
        for (ArchiveEntry victim : allDeletable) {
            if (totalBytes <= config.maxTotalArchiveBytes()) {
                break;
            }
            fileSystem.deleteRecursively(victim.directory);
            victim.deleted = true;
            totalBytes -= victim.sizeBytes;
        }
    }

    private List<ArchiveEntry> scanArchives(Path parentDir, boolean isTaskArchive, Set<Path> protectedDirectories)
        throws IOException {
        List<Path> dirs = fileSystem.listDirectories(parentDir);
        List<ArchiveEntry> entries = new ArrayList<ArchiveEntry>(dirs.size());
        for (Path dir : dirs) {
            Path normalized = dir.toAbsolutePath().normalize();
            boolean isProtected = protectedDirectories.contains(normalized);
            boolean completed = false;
            boolean unresolvedFault = false;
            boolean incomplete = false;
            long sortTimestamp = 0L;

            Path statusFile = normalized.resolve(STATUS_FILE_NAME);
            if (fileSystem.exists(statusFile)) {
                try {
                    String raw = new String(fileSystem.readBytes(statusFile), StandardCharsets.UTF_8);
                    JsonObject obj = codec.parseJsonObjectOrNull(raw);
                    if (obj != null) {
                        String status = getString(obj, "status", "");
                        completed = "COMPLETE".equals(status) || "COMPLETE_WITH_GAPS".equals(status);
                        incomplete = getBoolean(obj, "incomplete", false) || "INCOMPLETE".equals(status);
                        unresolvedFault = getBoolean(obj, "unresolvedFault", false);
                        sortTimestamp = getLong(obj, "closedAtEpochMillis", getLong(obj, "openedAtEpochMillis", 0L));
                    }
                } catch (IOException ignored) {
                    // Treat unreadable status file as protected so we never delete an uncertain directory
                    isProtected = true;
                }
            } else {
                // Missing status marker -> incomplete/protected
                incomplete = true;
            }

            if (incomplete || unresolvedFault) {
                isProtected = true;
            }
            long sizeBytes = fileSystem.directorySizeBytes(normalized);
            entries.add(new ArchiveEntry(normalized, isTaskArchive, completed, isProtected, sortTimestamp, sizeBytes));
        }
        return entries;
    }

    private static String getString(JsonObject obj, String key, String fallback) {
        JsonElement el = obj.get(key);
        return el != null && el.isJsonPrimitive() ? el.getAsString() : fallback;
    }

    private static boolean getBoolean(JsonObject obj, String key, boolean fallback) {
        JsonElement el = obj.get(key);
        return el != null && el.isJsonPrimitive() ? el.getAsBoolean() : fallback;
    }

    private static long getLong(JsonObject obj, String key, long fallback) {
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive()) {
            try {
                return el.getAsLong();
            } catch (RuntimeException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static final class ArchiveEntry {

        private final Path directory;
        private final boolean taskArchive;
        private final boolean completed;
        private final boolean protectedDir;
        private final long sortTimestampMillis;
        private final long sizeBytes;
        private boolean deleted;

        private ArchiveEntry(
            Path directory,
            boolean taskArchive,
            boolean completed,
            boolean protectedDir,
            long sortTimestampMillis,
            long sizeBytes) {
            this.directory = directory;
            this.taskArchive = taskArchive;
            this.completed = completed;
            this.protectedDir = protectedDir;
            this.sortTimestampMillis = sortTimestampMillis;
            this.sizeBytes = sizeBytes;
        }
    }
}
