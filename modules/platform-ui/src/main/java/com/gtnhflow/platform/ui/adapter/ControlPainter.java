package com.gtnhflow.platform.ui.adapter;

import java.util.function.Consumer;

import com.gtnhflow.platform.ui.PanelCanvas;
import com.gtnhflow.platform.ui.PanelRect;
import com.gtnhflow.platform.ui.adapter.unigui.Alignment;
import com.gtnhflow.platform.ui.adapter.unigui.Button;
import com.gtnhflow.platform.ui.adapter.unigui.Label;
import com.gtnhflow.platform.ui.adapter.unigui.ProgressBar;
import com.gtnhflow.platform.ui.adapter.unigui.TextEngine;
import com.gtnhflow.platform.ui.adapter.unigui.TextWidget;

/** Only plain text and theme colors go to the embedded controls. Commands stay with the frame. */
public final class ControlPainter {
    private final TextWidget.RenderContext context;

    public ControlPainter(PanelCanvas canvas) {
        context = new TextWidget.RenderContext() {
            public int width(String value) { return canvas.width(value); }
            public int lineHeight() { return canvas.lineHeight(); }
            public void text(String value, int x, int y, int color) { canvas.text(value, x, y, color); }
            public void fill(int x, int y, int w, int h, int color) { canvas.fill(x, y, w, h, color); }
        };
    }

    public void wrap(String text, int width, Consumer<String> lines) {
        TextEngine.appendWrappedParagraph(lines, text, width, context);
    }

    public boolean label(PanelRect area, String text, int color, int align) {
        Alignment alignment = align == 1 ? Alignment.CENTER : align == 2 ? Alignment.END : Alignment.START;
        return new Label(text).textAlignment(alignment).color(color).render(context, WidgetLayout.bounds(area));
    }

    public boolean button(PanelRect area, String title, int color, int disabledColor, boolean enabled,
        int mouseX, int mouseY, Consumer<Boolean> surface) {
        Button button = new Button(title).enabled(enabled);
        button.arrange(WidgetLayout.bounds(area));
        surface.accept(button.pointerInside(mouseX, mouseY));
        return button.renderButtonText(context, color, disabledColor);
    }

    public void progress(PanelRect area, int used, int capacity, int track, int fill) {
        new ProgressBar().range(0, Math.max(0, capacity)).value(used)
            .render(context, WidgetLayout.bounds(area), track, fill);
    }
}
