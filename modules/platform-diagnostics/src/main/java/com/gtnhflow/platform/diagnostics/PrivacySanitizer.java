package com.gtnhflow.platform.diagnostics;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Enforces the black-box privacy and filename safety boundary (specs/platform-diagnostics.md §1, §4, U02):
 * <ul>
 *   <li>Never stores account credentials, session/auth tokens, or player chat content.</li>
 *   <li>Preserves raw world coordinates verbatim on local disk (no coordinate obfuscation/shifting).</li>
 *   <li>Sanitizes directory and snapshot identifiers to local-safe ASCII tokens.</li>
 * </ul>
 */
final class PrivacySanitizer {

    private static final String[] SENSITIVE_KEY_TOKENS = {
        "password",
        "passwd",
        "pwd",
        "secret",
        "token",
        "credential",
        "apikey",
        "api_key",
        "auth",
        "cookie",
        "bearer",
        "sessionkey",
        "session_key",
        "chat",
        "whisper",
        "saymessage",
        "chatmessage",
        "chat_message",
        "chatcontent",
        "chat_content",
        "playerchat",
        "player_chat"
    };

    private static final Pattern BEARER_PATTERN = Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]+");
    private static final Pattern KV_SECRET_PATTERN = Pattern.compile(
        "(?i)\\b(access_?token|session_?token|auth_?token|password|passwd|secret|api_?key)\\s*[:=]\\s*[^\\s,;\"']+");
    private static final Pattern UNSAFE_ID_CHARS = Pattern.compile("[^A-Za-z0-9._-]");

    private static final int MAX_SAFE_ID_LENGTH = 64;

    PrivacySanitizer() {
    }

    boolean isSensitiveKey(String key) {
        if (key == null) {
            return false;
        }
        String normalized = key.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return false;
        }
        // Keep platform authorization / spatial-access telemetry fields (e.g. authorized, authorizationState,
        // accessDecision) while blocking credential/auth-token keys.
        if (normalized.equals("authorized")
            || normalized.equals("authorization")
            || normalized.equals("authorizationstate")
            || normalized.equals("authorization_state")
            || normalized.equals("spatialaccess")
            || normalized.equals("spatial_access")) {
            return false;
        }
        for (int i = 0; i < SENSITIVE_KEY_TOKENS.length; i++) {
            String token = SENSITIVE_KEY_TOKENS[i];
            if (normalized.contains(token)) {
                return true;
            }
        }
        return false;
    }

    Map<String, String> sanitizeMap(Map<String, String> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> sanitized = new LinkedHashMap<String, String>(source.size());
        int excludedCount = 0;
        for (Map.Entry<String, String> entry : source.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key == null || value == null) {
                continue;
            }
            if (isSensitiveKey(key)) {
                excludedCount++;
                continue;
            }
            sanitized.put(key, sanitizeFreeText(value));
        }
        if (excludedCount > 0) {
            sanitized.put("_excludedSensitiveFieldCount", Integer.toString(excludedCount));
        }
        return Collections.unmodifiableMap(sanitized);
    }

    String sanitizeFreeText(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String cleaned = BEARER_PATTERN.matcher(text).replaceAll("Bearer [EXCLUDED]");
        cleaned = KV_SECRET_PATTERN.matcher(cleaned).replaceAll("$1=[EXCLUDED]");
        return cleaned;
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
