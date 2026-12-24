/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * widgets/display/TextWidget.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

/** Plain text only. Never interpret markup in user or plugin strings. */
public class TextWidget {
    private final String text;
    private Alignment alignment = Alignment.START;
    private int color;

    public interface RenderContext {
        int width(String value);
        int lineHeight();
        void text(String value, int x, int y, int color);
        void fill(int x, int y, int width, int height, int color);
    }

    public TextWidget(String text) {
        this.text = normalize(text);
    }

    public TextWidget color(int color) {
        this.color = color;
        return this;
    }

    public TextWidget textAlignment(Alignment alignment) {
        this.alignment = alignment;
        return this;
    }

    private static String ellipsize(RenderContext context, String source, float availableWidth) {
        int length = source.length();
        int fit = largestPrefix(context, source, length, availableWidth, null);
        int withDots = largestPrefix(context, source, length, availableWidth, "...");
        int keep = Math.max(0, Math.min(fit - 1, withDots));
        while (keep > 0 && Character.isWhitespace(source.charAt(keep - 1))) keep--;
        if (keep > 0 && Character.isHighSurrogate(source.charAt(keep - 1))) keep--;
        return source.substring(0, keep) + "...";
    }

    private static int largestPrefix(RenderContext context, String source, int length, float limit, String suffix) {
        int low = 0;
        int high = length;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            // The font backend must never see half a surrogate pair.
            int end = mid;
            if (end < length && Character.isHighSurrogate(source.charAt(end - 1))) end++;
            String candidate = source.substring(0, end);
            if (suffix != null) {
                candidate = candidate + suffix;
            }
            if (context.width(candidate) <= limit) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        return low;
    }

    private static String normalize(String text) {
        return text == null ? "" : text;
    }

    public boolean render(RenderContext context, RectView bounds) {
        float width = bounds.width();
        if (text.isEmpty() || width <= 0 || bounds.height() < context.lineHeight()) return false;
        boolean clipped = context.width(text) > width;
        String shown = clipped ? ellipsize(context, text, width) : text;
        int textWidth = context.width(shown);
        if (textWidth <= width) {
            float drawX = alignedStart(bounds.x(), width, textWidth, alignment);
            float drawY = alignedStart(bounds.y(), bounds.height(), context.lineHeight(), Alignment.CENTER);
            context.text(shown, (int) drawX, (int) drawY, color);
        }
        return clipped;
    }

    // impl/text/TextEngine.alignedStart
    private static float alignedStart(float start, float available, float size, Alignment alignment) {
        switch (alignment == null ? Alignment.START : alignment) {
            case CENTER: return start + Math.max(0.0f, available - size) * 0.5f;
            case END: return start + Math.max(0.0f, available - size);
            default: return start;
        }
    }
}
