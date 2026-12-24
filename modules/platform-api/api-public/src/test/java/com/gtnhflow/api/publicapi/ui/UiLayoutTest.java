package com.gtnhflow.api.publicapi.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

class UiLayoutTest {
    private final UiCell slot = UiCell.target("target", SlotSnapshot.empty(0), " choose ");
    private final AsyncRequestVersion version = AsyncRequestVersion.INITIAL;

    @Test
    void geometryAndTargetsAreDefensiveCopies() {
        List<UiCell> cells = new ArrayList<>(Arrays.asList(slot, UiCell.label("child")));
        int[] parents = {-1, 0};
        UiLayout layout = UiLayout.tree(UiLayout.Direction.DOWN, cells, parents);
        parents[1] = -1;
        cells.clear();
        layout.parents()[0] = 5;
        assertArrayEquals(new int[] {-1, 0}, layout.parents());
        assertEquals(2, layout.cells().size());
        assertEquals(Collections.singleton("choose"), layout.dropIds());
        assertThrows(UnsupportedOperationException.class, layout.dropIds()::clear);
        assertThrows(UnsupportedOperationException.class, layout.cells()::clear);
    }

    @Test
    void invalidLayoutsAndAmbiguousEventsAreRejected() {
        List<UiCell> one = Collections.singletonList(slot);
        assertThrows(IllegalArgumentException.class, () -> UiLayout.grid(0, one));
        assertThrows(IllegalArgumentException.class, () -> UiLayout.grid(2, Arrays.asList(slot, slot)));
        assertThrows(IllegalArgumentException.class, () -> UiLayout.tree(UiLayout.Direction.DOWN, one, 0));
        assertThrows(IllegalArgumentException.class, () -> UiLayout.tree(UiLayout.Direction.RIGHT, one));
        assertThrows(IllegalArgumentException.class, () -> UiCell.target("x", SlotSnapshot.unknown(3), " "));
        assertThrows(IllegalArgumentException.class, () -> new UiPanelModel(version, Collections.emptyList(),
            Collections.singletonMap("choose", "a"), UiLayout.grid(1, one)));
    }

    @Test
    void identityIncludesLayoutAndButtonOrder() {
        Map<String, String> buttons = new LinkedHashMap<>();
        buttons.put("a", "A");
        buttons.put("b", "B");
        UiPanelModel old = new UiPanelModel(version, Collections.emptyList(), buttons);
        assertTrue(old.sameFrame(new UiPanelModel(version, Collections.emptyList(), buttons, UiLayout.empty())));
        assertFalse(old.sameFrame(new UiPanelModel(version, Collections.emptyList(), buttons,
            UiLayout.grid(1, Collections.singletonList(slot)))));
        buttons.remove("a");
        buttons.put("a", "A");
        assertFalse(old.sameFrame(new UiPanelModel(version, Collections.emptyList(), buttons)));
    }

    @Test
    void dropsCarryNoInventoryQuantityAndDoNotLeakItemDataThroughToString() {
        UiEntryKey key = new UiEntryKey("test", "panel");
        ItemKey item = new ItemKey("private:sample", 3);
        UiItemDrop drop = new UiItemDrop(UiItemDrop.Source.BOOKMARKS, item, version);
        UiCommand normal = new UiCommand(key, "choose", Collections.emptyMap(), 1);
        UiCommand command = UiCommand.itemDrop(key, "choose", drop, 1);
        assertNotEquals(normal, command);
        assertFalse(normal.itemDrop().isPresent());
        assertTrue(command.arguments().isEmpty());
        assertFalse(command.toString().contains("private"));
        assertEquals(item, command.itemDrop().get().item());
        assertEquals(command, UiCommand.itemDrop(key, "choose", drop, 1));
    }
}
