package com.gtnhflow.platform.diagnostics;

import java.util.regex.Pattern;

/**
 * Sanitizes archive directory and snapshot file identifiers to local-safe ASCII tokens so
 * free text or path-traversal characters never create illegal paths on disk
 * (specs/platform-diagnostics.md §1).
 *
 * <p>Diagnostic event payloads, fields, and raw world coordinates are never altered or redacted:
 * the black-box stays strictly local and simply never actively collects credentials or chat
 * (specs/platform-diagnostics.md §4, U02).
 */
final class ArchivePathSanitizer {

    private static final Pattern UNSAFE_ID_CHARS = Pattern.compile("[^A-Za-z0-9._-]");
    private static final int MAX_SAFE_ID_LENGTH = 64;

    ArchivePathSanitizer() {
    }

    String sanitizeIdForFilename(String rawId, String fallback) {
        if (rawId == null) {
            return fallback;
        }
        String trimmed = rawId.trim();
        if (trimmed.isEmpty()) {
            return fallback;
        }
        String replaced = UNSAFE_ID_CHARS.matcher(trimmed).replaceAll("_");
        while (replaced.contains("..")) {
            replaced = replaced.replace("..", "_");
        }
        while (replaced.startsWith(".")) {
            replaced = replaced.substring(1);
        }
        if (replaced.isEmpty()) {
            return fallback;
        }
        if (replaced.length() > MAX_SAFE_ID_LENGTH) {
            replaced = replaced.substring(0, MAX_SAFE_ID_LENGTH);
        }
        return replaced;
    }
}
