package com.gtnhflow.platform.ui;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.ui.UiItemDrop;
import com.gtnhflow.platform.ui.adapter.ViewerSource;

/** Integration driver. Hits actual painted text instead of dispatching internal command IDs. */
public final class TerminalDriver implements AutoCloseable, PanelCanvas, ViewerSource {

    private final UiHost host;
    private final PlayerCommands player;
    private final Map<String, int[]> positions = new LinkedHashMap<>();
    private final java.util.List<int[]> icons = new java.util.ArrayList<>();
    private Desk desk;
    private PanelSurface surface;

    public TerminalDriver(UiHost host, PlayerCommands player) {
        this.host = host;
        this.player = player;
        open(null);
    }

    private void open(PlayerTool tool) {
        desk = new Desk(host, player);
        desk.open(
            false,
            tool,
            tool == null ? null
                : tool.target()
                    .orElse(null));
        surface = new PanelSurface(host, this, desk);
        draw();
    }

    public void pick() {
        PlayerTool tool = desk.picking;
        if (tool == null) throw new AssertionError("No world selection requested");
        close();
        open(tool);
    }

    public boolean shows(String value) {
        return positions.keySet()
            .stream()
            .anyMatch(line -> line.contains(value));
    }

    public void draw() {
        positions.clear();
        icons.clear();
        surface.draw(this, 854, 480, -1, -1);
    }

    @Override
    public boolean item(ItemKey key, int x, int y, int size) {
        icons.add(new int[] { x + size / 2, y + size / 2 });
        return true;
    }

    public void selectRow(String detail) {
        int index = 0;
        for (com.gtnhflow.api.publicapi.ui.UiForm.Row row : host.model().entry.panel.form()
            .get()
            .rows()) {
            if (detail.equals(row.detail)) {
                int[] point = icons.get(index);
                surface.press(point[0], point[1], 0, false);
                surface.release(point[0], point[1], 0);
                draw();
                return;
            }
            index++;
        }
        throw new AssertionError("No displayed row " + detail);
    }

    public void click(String label) {
        int[] point = positions.get(label);
        if (point == null) throw new AssertionError("Missing " + label + " in " + positions.keySet());
        surface.press(point[0], point[1], 0, false);
        surface.release(point[0], point[1], 0);
        if (!desk.closing) draw();
    }

    public void doubleClick(String label) {
        int[] point = positions.get(label);
        click(label);
        surface.press(point[0], point[1], 0, false);
        surface.release(point[0], point[1], 0);
        draw();
    }

    public void applyAmount(String digits) {
        amount(digits);
        surface.activate();
        draw();
    }

    public long maximum() {
        return host.model().entry.panel.workspace()
            .get().suggestedMax;
    }

    public long missing() {
        return host.model().entry.panel.workspace()
            .get()
            .deficits()
            .values()
            .stream()
            .mapToLong(Long::longValue)
            .sum();
    }

    public void amount(String digits) {
        int[] plus = positions.get("+");
        int[] minus = positions.get("-");
        surface.press((plus[0] + minus[0]) / 2, plus[1], 0, false);
        for (char digit : digits.toCharArray()) surface.type(digit, false);
        draw();
    }

    @Override
    public void close() {
        surface.reset();
        desk.close();
    }

    public void text(String value, int x, int y, int argb) {
        positions.put(value, new int[] { x + width(value) / 2, y + 4 });
    }

    public void fill(int x, int y, int w, int h, int color) {}

    public int width(String value) {
        return value.length() * 7;
    }

    public int lineHeight() {
        return 9;
    }

    public int size(UiItemDrop.Source source) {
        return 0;
    }

    public Optional<ItemKey> read(UiItemDrop.Source side, int index) {
        return Optional.empty();
    }

    public Optional<ItemKey> draw(UiItemDrop.Source side, int index, int x, int y, ItemKey old) {
        throw new AssertionError();
    }
}
