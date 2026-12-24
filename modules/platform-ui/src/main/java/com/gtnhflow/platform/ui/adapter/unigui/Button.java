/*
 * UniGUI 1.8.1 — Copyright (c) 2026 Sixik. SPDX-License-Identifier: LGPL-3.0-or-later
 * widgets/interaction/Button.java
 * Modified by GTNH Flow, 2026-12-24. Java 8 client subset, see META-INF/gtnhflow/ui/NOTICE.txt.
 */
package com.gtnhflow.platform.ui.adapter.unigui;

/** The host decides when a primary press becomes a command and owns the button skin. */
public final class Button {
    private final String text;
    private final MutableRect layoutBounds = new MutableRect();
    private boolean enabled = true;
    private final int textPaddingX = 3;

    public Button(String text) {
        this.text = text;
    }

    public Button enabled(boolean enabled) {
        this.enabled = enabled;
        return this;
    }

    public void arrange(RectView bounds) {
        layoutBounds.set(bounds);
    }

    public RectView layoutBounds() {
        return layoutBounds;
    }

    public boolean pointerInside(int rootX, int rootY) {
        return enabled && layoutBounds.contains(rootX, rootY);
    }

    public boolean renderButtonText(TextWidget.RenderContext context, int textColor, int disabledColor) {
        float x = layoutBounds().x();
        float y = layoutBounds().y();
        float width = layoutBounds().width();
        float height = layoutBounds().height();
        float contentX = x + textPaddingX;
        float contentWidth = Math.max(0.0f, width - textPaddingX - textPaddingX);
        if (contentWidth <= 0.0f) return false;
        return new Label(text).textAlignment(Alignment.CENTER).color(enabled ? textColor : disabledColor)
            .render(context, new MutableRect(contentX, y, contentWidth, height));
    }
}
