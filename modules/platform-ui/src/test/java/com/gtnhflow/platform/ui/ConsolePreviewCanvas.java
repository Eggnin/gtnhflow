package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.font.GlyphVector;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.imageio.ImageIO;

/** Off-screen raster only. Layout and hit testing stay in the game renderer. */
final class ConsolePreviewCanvas implements PanelCanvas, AutoCloseable {
    private static final int SCALE = 3;
    private static final Font FONT = chooseFont();
    private final BufferedImage image;
    private final Graphics2D graphics;
    final Map<Rectangle, String> labels = new LinkedHashMap<>();

    ConsolePreviewCanvas(int width, int height) {
        image = new BufferedImage(width * SCALE, height * SCALE, BufferedImage.TYPE_INT_RGB);
        graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        fill(0, 0, width, height, 0xff27313a);
    }

    private static Font chooseFont() {
        for (String name : new String[] {"Microsoft YaHei", "SimHei", "Noto Sans CJK SC", "WenQuanYi Zen Hei", "Dialog"}) {
            Font font = new Font(name, Font.PLAIN, 8 * SCALE);
            if (font.canDisplayUpTo("急停待核对资源") == -1) return font;
        }
        // Keep geometry checks usable on minimal CI hosts without a CJK font.
        System.err.println("No Chinese font installed. UI preview glyphs may be missing.");
        return new Font(Font.DIALOG, Font.PLAIN, 8 * SCALE);
    }

    @Override
    public void fill(int x, int y, int width, int height, int argb) {
        graphics.setColor(new Color(argb, true));
        graphics.fillRect(x * SCALE, y * SCALE, width * SCALE, height * SCALE);
    }

    // Approximate vanilla advances independently of the installed font and display DPI.
    private static int advance(char c) {
        if (c > 127) return 9;
        if ("!.,:;i|".indexOf(c) >= 0) return 2;
        if ("'l`".indexOf(c) >= 0) return 3;
        if (" I[]t".indexOf(c) >= 0) return 4;
        if ("\"()*<>fk{}".indexOf(c) >= 0) return 5;
        return c == '@' || c == '~' ? 7 : 6;
    }

    @Override
    public int width(String value) {
        int total = 0;
        for (int i = 0; i < value.length(); i++) total += advance(value.charAt(i));
        return total;
    }

    @Override
    public int lineHeight() {
        return 9;
    }

    @Override
    public void text(String value, int x, int y, int argb) {
        int right = x + width(value);
        labels.put(new Rectangle(x, y, right - x, lineHeight()), value);
        assertTrue(x >= 0 && y >= 0 && right <= image.getWidth() / SCALE
            && y + lineHeight() <= image.getHeight() / SCALE,
            "Text outside viewport: " + value + " at " + x + "," + y + " to " + right);
        graphics.setColor(new Color(argb, true));
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            int cell = advance(c) * SCALE;
            GlyphVector glyph = FONT.createGlyphVector(graphics.getFontRenderContext(), new char[] {c});
            Rectangle ink = glyph.getPixelBounds(null, 0, 0);
            Graphics2D pen = (Graphics2D) graphics.create();
            try {
                pen.translate(x * SCALE, y * SCALE);
                pen.scale(Math.min(1, (cell - 1.0) / Math.max(1, ink.width)), 1);
                pen.drawGlyphVector(glyph, Math.max(0, (cell - ink.width) / 2) - ink.x, SCALE * 7);
            } finally {
                pen.dispose();
            }
            x += advance(c);
        }
    }

    void save(String name) throws IOException {
        Path directory = Files.createDirectories(Paths.get("build", "reports", "ui-preview"));
        Path file = directory.resolve(name + ".png").toAbsolutePath();
        assertTrue(ImageIO.write(image, "png", file.toFile()));
        System.out.println("UI preview (" + FONT.getFamily() + ") " + file);
    }

    @Override
    public void close() {
        graphics.dispose();
    }
}
