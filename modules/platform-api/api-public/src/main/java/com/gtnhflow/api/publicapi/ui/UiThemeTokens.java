package com.gtnhflow.api.publicapi.ui;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable theme token bundle decoupled from layout containers, base widgets, and business logic
 * (ARCHITECTURE_RULES.md §8.1, specs/platform-core.md §5).
 */
public final class UiThemeTokens {

    private final String themeId;
    private final Map<String, Integer> argbColors;
    private final float fontScale;
    private final int cornerRadiusPx;
    private final int spacingUnitPx;
    private final int borderWidthPx;
    private final int animationDurationMs;

    public UiThemeTokens(
        String themeId,
        Map<String, Integer> argbColors,
        float fontScale,
        int cornerRadiusPx,
        int spacingUnitPx,
        int borderWidthPx,
        int animationDurationMs) {
        this.themeId = requireNonBlank(themeId, "themeId");
        this.argbColors = copyColors(argbColors);
        if (Float.isNaN(fontScale) || Float.isInfinite(fontScale) || fontScale <= 0.0f) {
            throw new IllegalArgumentException("fontScale must be finite and > 0, got " + fontScale);
        }
        if (cornerRadiusPx < 0 || spacingUnitPx < 0 || borderWidthPx < 0 || animationDurationMs < 0) {
            throw new IllegalArgumentException("Theme dimension/timing tokens must be >= 0");
        }
        this.fontScale = fontScale;
        this.cornerRadiusPx = cornerRadiusPx;
        this.spacingUnitPx = spacingUnitPx;
        this.borderWidthPx = borderWidthPx;
        this.animationDurationMs = animationDurationMs;
    }

    public String themeId() {
        return themeId;
    }

    public Map<String, Integer> argbColors() {
        return argbColors;
    }

    public int colorOrDefault(String tokenName, int fallbackArgb) {
        Integer value = argbColors.get(Objects.requireNonNull(tokenName, "tokenName"));
        return value != null ? value.intValue() : fallbackArgb;
    }

    public float fontScale() {
        return fontScale;
    }

    public int cornerRadiusPx() {
        return cornerRadiusPx;
    }

    public int spacingUnitPx() {
        return spacingUnitPx;
    }

    public int borderWidthPx() {
        return borderWidthPx;
    }

    public int animationDurationMs() {
        return animationDurationMs;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    private static Map<String, Integer> copyColors(Map<String, Integer> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Integer> copy = new LinkedHashMap<String, Integer>(input.size());
        for (Map.Entry<String, Integer> entry : input.entrySet()) {
            copy.put(
                Objects.requireNonNull(entry.getKey(), "color token key"),
                Objects.requireNonNull(entry.getValue(), "color token value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof UiThemeTokens)) {
            return false;
        }
        UiThemeTokens other = (UiThemeTokens) o;
        return Float.compare(fontScale, other.fontScale) == 0
            && cornerRadiusPx == other.cornerRadiusPx
            && spacingUnitPx == other.spacingUnitPx
            && borderWidthPx == other.borderWidthPx
            && animationDurationMs == other.animationDurationMs
            && themeId.equals(other.themeId)
            && argbColors.equals(other.argbColors);
    }

    @Override
    public int hashCode() {
        return Objects.hash(themeId, argbColors, fontScale, cornerRadiusPx, spacingUnitPx, borderWidthPx, animationDurationMs);
    }

    @Override
    public String toString() {
        return "UiThemeTokens{themeId='" + themeId + "', colors=" + argbColors.size() + "}";
    }
}
