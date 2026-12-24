package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.ui.*;

final class WorkspaceTest extends DeskHarness {
    private final UiEntryKey key = new UiEntryKey("demo", "page");
    private final ItemKey item = new ItemKey("test:sample", 4);
    private final List<UiCommand> events = new ArrayList<>();
    private final Map<Integer, Long> gaps = new LinkedHashMap<>();
    private final List<int[]> items = new ArrayList<>();
    private UiPanelModel model;
    private int hovered, drawnSources;
    private boolean showCatalog;
    private int[] source;

    private UiPanelModel workspace(int version) {
        List<UiForm.Row> rows = new ArrayList<>();
        for (int i = 0; i < 74; i++) rows.add(new UiForm.Row("pick." + i, "样本" + i, "第 " + i + " 格", "64", item, i == 1));
        Map<String, String> actions = new LinkedHashMap<>();
        actions.put("refresh", "刷新");
        actions.put("mode", "选择");
        actions.put("select", "预览");
        UiForm form = new UiForm("库存", "暂无记录", "目标", rows,
            Collections.singletonList(new UiForm.Counter("quantity", "数量", 3, 1, Long.MAX_VALUE, 1)));
        List<UiCell> cells = Arrays.asList(UiCell.target("目标", SlotSnapshot.occupied(0, item, 3), "drop"),
            UiCell.item("子项", SlotSnapshot.occupied(1, item, 5)), UiCell.item("备用", SlotSnapshot.occupied(2, item, 4)));
        UiLayout tree = UiLayout.tree(UiLayout.Direction.DOWN, cells, -1, 0, 0);
        gaps.put(1, 2L);
        UiWorkspace overview = new UiWorkspace("队列", "关系图", "缺口", "仅缺口", 1, "edit", 7,
            gaps, Collections.singletonMap("时间", "2 s"));
        return new UiPanelModel(new AsyncRequestVersion(version), Collections.singletonList("预览后请核对"),
            actions, tree, form, overview);
    }

    private void mount() {
        model = workspace(1);
        host.registry().register(new UiSlotRegistration(key, UiSlotKind.NAVIGATION, "终端", 1, (kit, send) ->
            new UiViewHandle() {
                public UiEntryKey entryKey() { return key; }
                public UiPanelModel panel() { return model; }
                public void onCommand(UiCommand cmd) { events.add(cmd); }
                public void onDispose() {}
            }));
        open();
    }

    @Override void draw() {
        items.clear();
        super.draw();
    }

    @Override public boolean item(ItemKey key, int x, int y, int size) {
        assertTrue(x >= 0 && y >= 0 && x + size <= w && y + size <= h);
        items.add(new int[] {x + size / 2, y + size / 2, size});
        return true;
    }

    @Override public int size(UiItemDrop.Source side) { return showCatalog ? 2 : 0; }
    @Override public Optional<ItemKey> read(UiItemDrop.Source side, int index) { return Optional.of(item); }
    @Override public Optional<ItemKey> draw(UiItemDrop.Source side, int index, int x, int y, ItemKey prior) {
        drawnSources++;
        if (source == null) source = new int[] {x + 7, y + 7};
        return Optional.of(item);
    }

    @Override public void text(String value, int x, int y, int color) {
        super.text(value, x, y, color);
        if (value.contains("样本0") && value.contains("64")) hovered++;
    }

    @Test void bothSkinsKeepTheSameThreeAreasAndEveryMainActionReachable() {
        mount();
        for (int[] size : new int[][] {{320, 240}, {384, 240}, {480, 270}, {552, 320}, {640, 360}, {854, 480}, {1280, 720}}) {
            w = size[0];
            h = size[1];
            int[] slot = null;
            for (boolean light : new boolean[] { false, true }) {
                host.appearance(light, true);
                draw();
                assertTrue(text.containsKey("库存"));
                assertTrue(text.containsKey("目标"));
                assertTrue(text.containsKey("队列"));
                assertTrue(text.containsKey("预览"));
                assertTrue(text.containsKey("最大"));
                assertTrue(text.containsKey("仅缺口"));
                assertTrue(text.containsKey("全图"));
                assertEquals(16, items.get(0)[2]);
                if (slot != null) assertArrayEquals(slot, items.get(0));
                slot = items.get(0);
                assertEquals(light ? 0xff8b8b8b : 0xff2c2c2c, ConsoleThemes.resolve(host.model().theme, "slot"));
                assertEquals(light ? 0xffc6c6c6 : 0xff4a4948, ConsoleThemes.resolve(host.model().theme, "shell"));
                surface.press(slot[0], slot[1], 0, false);
                assertEquals("pick.0", events.get(events.size() - 1).commandId());
                draw();
                click("最大");
                assertEquals("edit", events.get(events.size() - 1).commandId());
                assertEquals("7", events.get(events.size() - 1).arguments().get("quantity"));
                draw();
                click("预览");
                assertEquals("select", events.get(events.size() - 1).commandId());
            }
        }
    }

    @Test void selectionAndTreeControlsNeverDispatchAnUnrelatedAction() {
        mount();
        int[] slot = items.get(0);
        surface.draw(this, w, h, slot[0], slot[1]);
        assertTrue(hovered > 0);
        click("仅缺口");
        draw();
        assertTrue(desk.editor.markedOnly);
        click("全图");
        draw();
        click("缺 2");
        draw();
        assertTrue(text.containsKey("100%"));
        assertTrue(events.isEmpty());
        model = workspace(2);
        surface.press(slot[0], slot[1], 0, false);
        assertTrue(events.isEmpty());
    }

    @Test void sideDragIsReadOnlyAndACanceledGestureNeverReachesTheNewView() {
        showCatalog = true;
        mount();
        assertTrue(drawnSources > 0);
        int[] target = items.stream().filter(point -> point[2] > 16).findFirst().get();
        surface.press(source[0], source[1], 0, false);
        surface.release(target[0], target[1], 0);
        assertEquals(1, events.size());
        assertTrue(events.get(0).itemDrop().isPresent());
        draw();
        surface.press(source[0], source[1], 0, false);
        host.appearance(true, true);
        draw();
        surface.release(target[0], target[1], 0);
        assertEquals(1, events.size());
        desk.show(Desk.Overlay.REVIEW);
        drawnSources = 0;
        draw();
        assertEquals(0, drawnSources);
    }
}
