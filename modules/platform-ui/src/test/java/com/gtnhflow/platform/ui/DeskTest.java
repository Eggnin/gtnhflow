package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.api.publicapi.ui.UiCommand;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiForm;
import com.gtnhflow.api.publicapi.ui.UiLayout;
import com.gtnhflow.api.publicapi.ui.UiPanelModel;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;
import com.gtnhflow.api.publicapi.ui.UiViewHandle;

final class DeskTest extends DeskHarness {
    private final List<UiCommand> delivered = new ArrayList<>();
    private final UiEntryKey key = new UiEntryKey("alpha", "first");
    private UiPanelModel data = model(1);
    private int grants, opens, disposed;
    private TargetRef pointed = target(1);
    private final PlayerTool tool = new PlayerTool("sample", "绑定设备", "允许查看", () -> Optional.of(pointed),
        expected -> { grants++; return "已确认"; });

    private UiPanelModel model(int version) {
        List<UiForm.Row> rows = new ArrayList<>();
        for (int i = 0; i < 70; i++) rows.add(new UiForm.Row("row." + i, "选项" + i, "第 " + i + " 项",
            "× 8", null, i == 1));
        UiForm form = new UiForm("对象", "无内容", "详情", rows, Collections.singletonList(
            new UiForm.Counter("n", "数量", 1, 1, 64, 1)));
        return new UiPanelModel(new AsyncRequestVersion(version), Collections.singletonList("只核对选择，不发出动作"),
            Collections.singletonMap("reset", "检查选择"), UiLayout.empty(), form);
    }

    private void register(UiEntryKey id, String title, UiSlotKind kind) {
        host.registry().register(new UiSlotRegistration(id, kind, title, 1, (kit, send) -> {
            opens++;
            return new UiViewHandle() {
                public UiEntryKey entryKey() { return id; }
                public UiPanelModel panel() { return data; }
                public void onCommand(UiCommand cmd) { delivered.add(cmd); }
                public void onDispose() { disposed++; }
            };
        }));
    }

    private void setup() {
        register(key, "对象管理", UiSlotKind.NAVIGATION);
        register(new UiEntryKey("beta", "second"), "另一入口", UiSlotKind.NAVIGATION);
        host.attachTools(key, Collections.singletonList(tool));
    }

    private void editQuantity() {
        int[] left = text.get("-");
        int[] right = text.get("+");
        surface.press((left[0] + right[0]) / 2, left[1], 0, false);
        assertTrue(desk.editor.editing("field:n"));
    }

    @Test
    void objectHomesAndPrimaryActionsRemainReachableInBothModes() {
        setup();
        for (boolean day : new boolean[] { false, true }) {
            host.appearance(day, true);
            for (int[] size : new int[][] {{320, 240}, {420, 245}, {510, 285}, {640, 360}, {854, 480}, {1280, 720}}) {
                w = size[0];
                h = size[1];
                open();
                assertFalse(text.keySet().stream().anyMatch(label -> label.toLowerCase(java.util.Locale.ROOT).contains("flow")));
                assertTrue(text.containsKey("检查选择"));
                click("另一入口");
                draw();
                assertEquals("beta", host.model().entry.key.pluginId());
                click("任务");
                draw();
                assertTrue(text.containsKey("当前任务"));
                click("设备");
                draw();
                assertTrue(text.containsKey("绑定设备"));
                openSettings();
                draw();
                assertTrue(text.containsKey("终端外观"));
                click(day ? "黑色" : "白色");
                draw();
                assertEquals(!day, host.model().day);
                click(day ? "白色" : "黑色");
                draw();
                click("对象管理");
                draw();
                click("检查选择");
                assertEquals("reset", delivered.get(delivered.size() - 1).commandId());
                assertEquals(0, grants);
                desk.close();
            }
        }
        assertEquals(opens, disposed);
        assertEquals(12, delivered.size());
    }

    private void openSettings() {
        PanelRect frame = new PanelLayout(w, h, host.model().layout).frame;
        int side = frame.h < 275 ? 16 : 18;
        surface.press(frame.right() - (frame.w < 416 ? 5 : 7) - (side + 2) * 2 - side / 2,
            frame.end() - 5 - side / 2, 0, false);
    }

    @Test void switchingModesKeepsTypedQuantityAndDoesNotRecreateOrDispatchTheView() {
        setup();
        open();
        editQuantity();
        surface.type('1', false);
        surface.type('6', false);
        draw();
        openSettings();
        draw();
        click("白色");
        draw();
        assertEquals(ConsoleThemes.terminal(true), host.kit().themeTokens());
        click("黑色");
        draw();
        click("对象管理");
        draw();
        assertEquals(1, opens);
        assertTrue(delivered.isEmpty());
        click("检查选择");
        click("检查选择");
        assertEquals(1, delivered.size());
        assertEquals("16", delivered.get(0).arguments().get("n"));
        assertFalse(service.stopped);
    }

    @Test void keyboardAndPagingUseTheSamePublishedTargetsAsThePointer() {
        setup();
        open();
        for (int i = 0; i < 80 && !"search".equals(desk.input.focus()); i++) surface.focus(1);
        assertEquals("search", desk.input.focus());
        surface.activate();
        surface.type('6', false);
        surface.type('9', false);
        draw();
        assertFalse(text.containsKey("选项0"));
        click("选项69");
        assertEquals("row.69", delivered.get(0).commandId());
        draw();
        surface.focus(-1);
        assertNotNull(desk.input.focus());
        data = model(2);
        click("检查选择");
        assertEquals(1, delivered.size());
        assertTrue(service.events.stream().anyMatch(e -> "rejected".equals(e.reasonCode())));
    }

    @Test void malformedOrExcessiveQuantityDoesNotFallThroughAndPresetRecovers() {
        setup();
        open();
        editQuantity();
        for (char c : "9999999999999999999".toCharArray()) surface.type(c, false);
        draw();
        click("检查选择");
        assertTrue(delivered.isEmpty());
        draw();
        click("8");
        draw();
        click("检查选择");
        assertEquals("8", delivered.get(0).arguments().get("n"));
    }

    @Test void staleTaskOrRestrictionCannotAffectAReplacementAndModalBlocksClicksBehindIt() {
        tasks.add(task(TaskState.PAUSED, 1));
        open();
        click("取消任务");
        draw();
        assertTrue(text.containsKey("确认取消"));
        openSettings();
        assertEquals(Desk.Page.TASKS, desk.page);
        tasks.set(0, task(TaskState.PAUSED, 2));
        click("确认取消");
        assertEquals(0, cancels);
        restrictions.add(restriction(1));
        draw();
        click("核对资源");
        draw();
        restrictions.set(0, restriction(2));
        click("已核对，解除此项");
        assertEquals(0, clears);
        draw();
        click("已核对，解除此项");
        assertEquals(1, clears);
        assertEquals(0, resumes);
        draw();
        click("恢复任务");
        assertEquals(1, resumes);
    }

    @Test void playerToolRequiresARealPickerRoundTripAndAnUnchangedLiveInstance() {
        setup();
        open();
        click("设备");
        draw();
        click("绑定设备");
        assertSame(tool, desk.picking);
        assertTrue(desk.closing);
        assertEquals(0, grants);
        desk.close();
        desk = new Desk(host, commands);
        desk.open(false, tool, pointed);
        surface = new PanelSurface(host, this, desk);
        draw();
        pointed = target(2);
        click("确认授权");
        assertEquals(0, grants);
        desk.close();
        desk = new Desk(host, commands);
        desk.open(false, tool, pointed);
        surface = new PanelSurface(host, this, desk);
        draw();
        click("确认授权");
        click("确认授权");
        assertEquals(1, grants);
        host.registry().unregister(key);
        assertTrue(host.tools().isEmpty());
    }

    @Test void aSecondClickAtTheSamePositionCannotClearAnotherRecord() {
        restrictions.add(restriction(1));
        restrictions.add(new com.gtnhflow.api.publicapi.action.UnresolvedRestriction(
            new com.gtnhflow.api.publicapi.id.ResourceKey("test", new DimensionId(0), "second"),
            new com.gtnhflow.api.publicapi.id.TaskId("second"), new com.gtnhflow.api.publicapi.id.ActionId("other"),
            "UNKNOWN", "expected", "observed", new DimensionId(0), target(2).position(), 2));
        open();
        int[] point = text.get("已核对，解除此项");
        click("已核对，解除此项");
        draw();
        surface.press(point[0], point[1], 0, false);
        assertEquals(1, clears);
        assertEquals(1, restrictions.size());
        assertEquals("second", restrictions.get(0).resourceKey().canonicalId());
    }

    @Test void revokingADeviceDisposesHiddenDataBeforeReturningToThePage() {
        setup();
        devices.add(pointed);
        open();
        click("设备");
        draw();
        click("撤销此处授权");
        draw();
        click("确认撤销");
        assertTrue(devices.isEmpty());
        assertNull(host.model().entry);
        assertEquals(1, disposed);
        draw();
        click("对象管理");
        assertEquals(2, opens);
        assertTrue(delivered.isEmpty());
    }

    @Test void stoppedHostPinsTheResetPromptAndNeverAllowsBackgroundCommands() {
        setup();
        open();
        service.stopped = true;
        click("检查选择");
        assertTrue(delivered.isEmpty());
        draw();
        click("检查后复位");
        draw();
        click("全部暂停");
        assertEquals(1, pauses);
        assertTrue(service.stopped);
        draw();
        click("确认复位");
        assertFalse(service.stopped);
        assertEquals(0, resumes);
        draw();
        host.sessionChanged(new SessionId("next"), new DimensionId(0));
        click("全部暂停");
        assertEquals(1, pauses);
        assertFalse(desk.valid());
    }

    @Test void navigationOverflowIsGroupedAndDisposalInvalidatesTheLastFrame() {
        setup();
        register(new UiEntryKey("alpha", "quick"), "便捷工具", UiSlotKind.QUICK_TOOLBAR);
        register(new UiEntryKey("alpha", "prefs"), "单独偏好", UiSlotKind.SETTINGS);
        register(new UiEntryKey("alpha", "status"), "进度", UiSlotKind.STATUS_HUD);
        open();
        assertEquals(1, opens);
        assertFalse(host.progress(task(TaskState.RUNNING, 1)).isPresent());
        assertEquals(2, opens);
        click("扩展");
        draw();
        click("工具 · 便捷工具");
        draw();
        assertEquals(UiSlotKind.QUICK_TOOLBAR, host.model().entry.kind);
        click("扩展");
        draw();
        click("设置 · 单独偏好");
        draw();
        assertEquals(UiSlotKind.SETTINGS, host.model().entry.kind);
        host.registry().unregisterAllForPlugin("alpha");
        click("检查选择");
        assertTrue(delivered.isEmpty());
        draw();
        assertEquals(Desk.Page.TASKS, desk.page);
    }

    @Test void bothTerminalPalettesRespectTextAndStateContrast() {
        for (boolean day : new boolean[] { false, true }) {
            UiThemeTokens theme = ConsoleThemes.terminal(day);
            for (String background : Arrays.asList("shell", "panel", "tile", "well", "high")) {
                for (String ink : Arrays.asList("ink", "mid", "dim", "accent", "warn", "bad", "ok")) {
                    contrast(theme, ink, background);
                }
            }
            contrast(theme, "on", "accent");
            contrast(theme, "on", "shine");
        }
    }

    private static void contrast(UiThemeTokens theme, String a, String b) {
        double x = luma(theme.argbColors().get(a)) + 0.05;
        double y = luma(theme.argbColors().get(b)) + 0.05;
        assertTrue(Math.max(x, y) / Math.min(x, y) >= 4.5, () -> theme.themeId() + " " + a + "/" + b);
    }

    private static double luma(int color) {
        return 0.2126 * channel(color >> 16) + 0.7152 * channel(color >> 8) + 0.0722 * channel(color);
    }

    private static double channel(int value) {
        double x = (value & 255) / 255.0;
        return x <= 0.04045 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4);
    }
}
