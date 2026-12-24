package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;

/** A modal owns every input target except the host pause button. */
final class DeskDialogs {
    private DeskDialogs() {}

    static void draw(Desk d, PanelWidgets ui, DeskLayout layout) {
        PanelRect safe = layout.frame.below(layout.header.h + layout.gap + 4).pad(6);
        int width = Math.min(336, safe.w - 8);
        PanelRect r = safe.center(width, Math.min(184, safe.h - 6));
        ui.fill(new PanelRect(r.x + 3, r.y + 3, r.w, r.h), "shadow");
        DeskPaint.pane(ui, r);
        ui.border(r, "accent");
        PanelRect body = r.pad(8);
        PanelRect header = body.top(18);
        PanelRect content = body.below(22).above(25);
        PanelRect buttons = body.bottom(20);
        switch (d.overlay) {
            case REVIEW:
                review(d, ui, header, content, buttons);
                break;
            case MORE:
                extensions(d, ui, header, content, buttons);
                break;
            case FACES:
                ui.label(header, "选择盖板所在的面", "accent");
                String[] faces = { "下", "上", "北", "南", "西", "东" };
                for (PlayerTool tool : d.host.tools()) {
                    if (!tool.id.startsWith("face.")) continue;
                    int i = Integer.parseInt(tool.id.substring(5));
                    PanelRect cell = DeskLayout.column(content.below(i / 3 * 27).top(23), i % 3, 3, 4);
                    DeskPaint.button(ui, cell, faces[i] + " · " + i, d.input.bind("side." + i, () -> d.choose(tool)), false);
                }
                back(d, ui, buttons);
                break;
            default:
                ui.label(header, d.dialogTitle, "accent");
                boolean last = DeskForms.paragraphs(ui, content, d.dialogLines, d.input, "dialog",
                    d.dialogPage, p -> d.dialogPage = p);
                if (d.overlay == Desk.Overlay.CONFIRM) {
                    back(d, ui, DeskLayout.column(buttons, 0, 2, 5));
                    DeskPaint.button(ui, DeskLayout.column(buttons, 1, 2, 5), d.confirmLabel,
                        last ? d.input.bind("approve", d::accept) : null, true);
                } else back(d, ui, buttons);
        }
    }

    private static void back(Desk d, PanelWidgets ui, PanelRect r) {
        DeskPaint.button(ui, r, "返回", d.input.bind("back", () -> d.show(Desk.Overlay.NONE)), false);
    }

    private static void review(Desk d, PanelWidgets ui, PanelRect header, PanelRect content, PanelRect buttons) {
        int total = d.restrictions.size();
        ui.label(header, "待核对资源", "warn");
        if (total == 0) {
            DeskPaint.empty(ui, content, "没有待核对的资源");
            back(d, ui, buttons);
            return;
        }
        int current = PanelLayout.clamp(d.reviewIndex, 0, total - 1);
        UnresolvedRestriction row = d.restrictions.get(current);
        if (total > 1) {
            DeskPaint.pager(ui, header.right(115), current, total, d.input, "resource",
                i -> { d.reviewIndex = i; d.dialogPage = 0; });
        }
        List<String> lines = Arrays.asList("维度 " + row.dimensionId().value() + "   " + row.location(),
            "资源  " + row.resourceKey(), "预期  " + known(row.expectedSummary()), "实测  " + known(row.observedSummary()),
            "原因  " + known(row.reasonCode()), "请先核对实际现场。解除仅影响这一项，不会自动重试。");
        boolean last = DeskForms.paragraphs(ui, content, lines, d.input, "review", d.dialogPage, p -> d.dialogPage = p);
        back(d, ui, DeskLayout.column(buttons, 0, 2, 5));
        DeskPaint.button(ui, DeskLayout.column(buttons, 1, 2, 5), "已核对，解除此项",
            last ? d.input.bind("clear", () -> d.clear(row)) : null, true);
    }

    private static String known(String text) { return text.trim().isEmpty() ? "未知" : text; }

    private static void extensions(Desk d, PanelWidgets ui, PanelRect header, PanelRect content, PanelRect buttons) {
        ui.label(header, "扩展入口", "accent");
        List<UiSlotRegistration> entries = extras(d);
        int per = Math.max(1, content.h / 21);
        int pages = Math.max(1, 1 + (entries.size() - 1) / per);
        int page = Math.min(d.dialogPage, pages - 1);
        if (pages > 1) DeskPaint.pager(ui, header.right(110), page, pages, d.input, "extra", p -> d.dialogPage = p);
        for (int i = 0; i < per && page * per + i < entries.size(); i++) {
            UiSlotRegistration item = entries.get(page * per + i);
            String section = item.slotKind() == UiSlotKind.QUICK_TOOLBAR ? "工具" :
                item.slotKind() == UiSlotKind.SETTINGS ? "设置" : "页面";
            DeskPaint.button(ui, content.below(i * 21).top(19), section + " · " + d.title(item),
                d.input.bind("extra." + i, () -> d.entry(item)), false);
        }
        back(d, ui, buttons);
    }

    static List<UiSlotRegistration> extras(Desk d) {
        List<UiSlotRegistration> entries = new ArrayList<>();
        if (d.navigation.size() > 3) entries.addAll(d.navigation.subList(3, d.navigation.size()));
        entries.addAll(d.host.registry().entries(UiSlotKind.QUICK_TOOLBAR));
        entries.addAll(d.host.registry().entries(UiSlotKind.SETTINGS));
        return entries;
    }
}
