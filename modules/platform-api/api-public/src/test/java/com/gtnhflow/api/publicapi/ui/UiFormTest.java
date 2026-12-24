package com.gtnhflow.api.publicapi.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

class UiFormTest {
    private final UiForm.Row a = new UiForm.Row("a", "A", "", "2", null, true);
    private final UiForm.Row b = new UiForm.Row("b", "B", "", "1", null, false);
    private final UiForm.Counter count = new UiForm.Counter("n", "数量", 2, 0, Long.MAX_VALUE, 2);

    private UiForm form(List<UiForm.Row> rows) {
        return new UiForm("列表", "暂无选项", "详情", rows, Collections.singletonList(count));
    }

    private UiPanelModel panel(UiForm form) {
        return new UiPanelModel(AsyncRequestVersion.INITIAL, Collections.emptyList(),
            Collections.singletonMap("submit", "确认"), UiLayout.empty(), form);
    }

    @Test void changesInOrderOrSelectionInvalidateAnOldSnapshot() {
        List<UiForm.Row> rows = new ArrayList<>(Arrays.asList(a, b));
        UiForm original = form(rows);
        rows.clear();
        assertEquals(2, original.rows().size());
        assertThrows(UnsupportedOperationException.class, () -> original.rows().clear());
        assertThrows(UnsupportedOperationException.class, () -> original.counters().clear());
        assertThrows(UnsupportedOperationException.class, () -> original.rowIds().clear());
        assertTrue(panel(original).sameFrame(panel(form(Arrays.asList(a, b)))));
        assertFalse(panel(original).sameFrame(panel(form(Arrays.asList(b, a)))));
        assertFalse(panel(original).sameFrame(panel(form(Arrays.asList(
            new UiForm.Row("a", "A", "", "2", null, false), b)))));
        assertFalse(panel(original).sameFrame(panel(null)));
    }

    @Test void duplicateCommandsAndInvalidStepsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> form(Arrays.asList(a, a)));
        assertThrows(IllegalArgumentException.class, () -> panel(form(Collections.singletonList(
            new UiForm.Row("submit", "A", "", "", null, false)))));
        assertThrows(IllegalArgumentException.class, () -> new UiPanelModel(AsyncRequestVersion.INITIAL,
            Collections.emptyList(), Collections.emptyMap(), UiLayout.grid(1, Collections.singletonList(
                UiCell.target("选择", SlotSnapshot.empty(0), "a"))), form(Collections.singletonList(a))));
        assertThrows(IllegalArgumentException.class, () -> new UiForm.Counter("n", "输入", 1, 0, 3, 2));
        assertThrows(IllegalArgumentException.class, () -> new UiForm.Counter("n", "输入", 0, 0, 1, 0));
        assertTrue(count.accepts(Long.MAX_VALUE - 1));
        assertFalse(count.accepts(Long.MAX_VALUE));
        assertFalse(count.accepts(Long.MIN_VALUE));
    }

    @Test void workspaceIndicatorsAndTaskStatusAreBoundToOneImmutableFrame() {
        java.util.Map<Integer, Long> gaps = new java.util.LinkedHashMap<>();
        gaps.put(0, 2L);
        UiWorkspace board = new UiWorkspace("进度", "关系图", "差额", "筛选", 0, "change", 9, gaps, Collections.emptyMap());
        gaps.clear();
        assertEquals(2L, board.deficits().get(0));
        assertThrows(UnsupportedOperationException.class, board.deficits()::clear);
        UiLayout diagram = UiLayout.tree(UiLayout.Direction.DOWN, Collections.singletonList(
            UiCell.item("节点", SlotSnapshot.occupied(0, new com.gtnhflow.api.publicapi.model.ItemKey("test:x", 0), 3))), -1);
        UiForm form = form(Collections.singletonList(a));
        assertThrows(IllegalArgumentException.class, () -> new UiPanelModel(AsyncRequestVersion.INITIAL,
            Collections.emptyList(), Collections.singletonMap("change", "普通命令"), diagram, form, board));
        UiWorkspace invalid = new UiWorkspace("进度", "关系图", "差额", "筛选", 0, null, 0,
            Collections.singletonMap(0, 4L), Collections.emptyMap());
        assertThrows(IllegalArgumentException.class, () -> new UiPanelModel(AsyncRequestVersion.INITIAL,
            Collections.emptyList(), Collections.emptyMap(), diagram, form, invalid));
        UiProgress one = new UiProgress(new com.gtnhflow.api.publicapi.id.TaskId("a"), null, 1, 2, "进度");
        UiProgress other = new UiProgress(new com.gtnhflow.api.publicapi.id.TaskId("b"), null, 1, 2, "进度");
        assertFalse(UiPanelModel.status(AsyncRequestVersion.INITIAL, one).sameFrame(
            UiPanelModel.status(AsyncRequestVersion.INITIAL, other)));
    }
}
