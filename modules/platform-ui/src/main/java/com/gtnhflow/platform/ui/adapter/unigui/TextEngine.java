/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * impl/text/TextEngine.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

import java.util.function.Consumer;

/** Word wrapping for one sanitized paragraph, measured by the host's scaled font. */
public final class TextEngine {
    private TextEngine() {}

    public static void appendWrappedParagraph(Consumer<String> lines, String plain, int maxWidth,
        TextWidget.RenderContext context) {
        int end = plain.length();
        int lineStart = skipLeadingWhitespace(plain, 0, end);
        while (lineStart < end) {
            int index = lineStart;
            int lastFittingEnd = lineStart;
            int lastBreakStart = -1;
            float lineWidth = 0.0f;
            boolean emitted = false;

            while (index < end) {
                int codePoint = plain.codePointAt(index);
                int next = plain.offsetByCodePoints(index, 1);
                lineWidth += context.width(plain.substring(index, next));
                if (Character.isWhitespace(codePoint)) {
                    lastBreakStart = index;
                }

                if (lineWidth > maxWidth) {
                    if (lastBreakStart > lineStart) {
                        int breakEnd = stripTrailingWhitespace(plain, lineStart, lastBreakStart);
                        if (breakEnd > lineStart) {
                            lines.accept(plain.substring(lineStart, breakEnd));
                        }
                        lineStart = skipLeadingWhitespace(plain, lastBreakStart, end);
                    } else if (lastFittingEnd > lineStart) {
                        lines.accept(plain.substring(lineStart, lastFittingEnd));
                        lineStart = skipLeadingWhitespace(plain, lastFittingEnd, end);
                    } else {
                        lines.accept(plain.substring(lineStart, next));
                        lineStart = skipLeadingWhitespace(plain, next, end);
                    }
                    emitted = true;
                    break;
                }

                if (!Character.isWhitespace(codePoint)) {
                    lastFittingEnd = next;
                }
                index = next;
            }

            if (!emitted) {
                int lineEnd = stripTrailingWhitespace(plain, lineStart, end);
                if (lineEnd > lineStart) lines.accept(plain.substring(lineStart, lineEnd));
                break;
            }
        }
    }

    private static int skipLeadingWhitespace(String text, int start, int end) {
        int index = start;
        while (index < end && Character.isWhitespace(text.codePointAt(index))) {
            index = text.offsetByCodePoints(index, 1);
        }
        return index;
    }

    private static int stripTrailingWhitespace(String text, int start, int end) {
        int index = end;
        while (index > start) {
            int previous = text.offsetByCodePoints(index, -1);
            if (!Character.isWhitespace(text.codePointAt(previous))) break;
            index = previous;
        }
        return index;
    }
}
