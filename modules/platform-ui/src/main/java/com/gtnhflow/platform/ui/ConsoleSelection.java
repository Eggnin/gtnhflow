package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.List;

import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.platform.ui.ConsoleModel.Page;

/** One selection, with independent paging for long evidence or plugin content. */
final class ConsoleSelection {
    private final PanelWidgets ui;
    private final ConsoleModel m;
    private final int count;
    private final PluginLayout content;

    ConsoleSelection(PanelWidgets ui, ConsoleModel model, PluginLayout content) {
        this.content = content;
        this.ui = ui;
        m = model;
        count = m.page == Page.TASKS ? m.tasks.size()
            : m.page == Page.RESTRICTIONS ? m.restrictions.size() : m.entries.size();
    }

    void draw(PanelRect panel) {
        ui.box(panel, "panel", false);
        String heading = m.page == Page.TASKS ? "任务队列" : m.page == Page.RESTRICTIONS ? "待核对资源" : "插件入口";
        PanelRect body = header(ui, panel, PanelIcon.valueOf(m.page.name()), heading, m.index, count);
        int height = Math.min(26, (panel.h - 12) / 8);
        if (m.page == Page.PLUGINS) {
            PanelRect back = panel.pad(6).top(height).before(111).right(50);
            ui.button(back, "返回终端", "page:OVERVIEW");
        }
        if (count == 0) {
            empty(body);
            return;
        }
        if (count > 1 && body.w >= 324) {
            int width = body.w / 3;
            list(body.left(width));
            body = body.after(width + 5);
        }
        PanelRect controls = body.bottom(height);
        if (m.page == Page.RESTRICTIONS) {
            boolean local = m.restrictions.get(m.index).dimensionId().equals(m.dimension);
            ui.button(controls, local ? "现场核对并解除限制" : "请前往目标维度核对", local ? "clear" : null, "warn");
        } else if (m.page == Page.TASKS) {
            TaskState state = m.tasks.get(m.index).state();
            boolean resume = state == TaskState.PAUSED || state == TaskState.RECONCILING;
            ui.button(controls.column(0, 2, 4), resume ? "恢复任务" : "暂停任务",
                state.isTerminal() || resume && m.stopped ? null : resume ? "resume" : "pause", "accent");
            ui.button(controls.column(1, 2, 4), "取消任务", state == TaskState.PAUSED ? "cancel" : null, "bad");
        }
        details(m.page == Page.PLUGINS ? body : body.above(height + 4));
    }

    static PanelRect header(PanelWidgets ui, PanelRect panel, PanelIcon icon, String title, int index, int count) {
        PanelRect area = panel.pad(6);
        int height = Math.min(26, area.h / 8);
        PanelRect bar = area.top(height);
        icon.paint(ui, bar.left(height));
        ui.label(bar.after(height + 4).before(icon == PanelIcon.PLUGINS ? 163 : 112), title, "ink");
        ui.button(bar.before(79).right(24), "<", count > 1 ? "prev" : null);
        ui.center(bar.before(24).right(55), (count == 0 ? 0 : index + 1) + " / " + count, "mid");
        ui.button(bar.right(24), ">", count > 1 ? "next" : null);
        return area.below(height + 5);
    }

    private void list(PanelRect rail) {
        ui.box(rail, "screen", true);
        PanelRect inside = rail.pad(3);
        PanelRows rows = PanelRows.centered(inside, count, 23, m.index);
        for (int i = rows.first; i < rows.end; i++) {
            String text = m.page == Page.TASKS ? m.tasks.get(i).taskId().value()
                : m.page == Page.RESTRICTIONS ? m.restrictions.get(i).resourceKey().canonicalId()
                : m.entries.get(i).title;
            PanelRect row = rows.row(i).above(2);
            ui.button(row, text, "select:" + i, i == m.index ? "accent" : "mid");
            if (i == m.index) ui.fill(row.left(2), "accent");
        }
    }

    private void empty(PanelRect area) {
        ui.box(area, "screen", true);
        PanelRect center = area.center(area.w - 10, 80);
        PanelIcon.valueOf(m.page.name()).paint(ui, center.top(28));
        String title = m.page == Page.TASKS ? "暂无活动任务"
            : m.page == Page.RESTRICTIONS ? "没有待核对的资源" : "暂无插件入口";
        String help = m.page == Page.TASKS ? "可在这里暂停、恢复，暂停后可取消。"
            : m.page == Page.RESTRICTIONS ? "结果不明确的操作会在这里列出。" : "可从设置查看已注册的插件和工具。";
        ui.center(center.below(30).top(20), title, "white");
        ui.center(center.below(52), help, "pale");
    }

    private void details(PanelRect area) {
        ui.box(area, "screen", true);
        PanelRect inside = area.pad(5);
        List<Line> lines = new ArrayList<>();
        int width = inside.w - 2;
        if (m.page == Page.RESTRICTIONS) {
            UnresolvedRestriction item = m.restrictions.get(m.index);
            wrap(lines, width, location(item), "accent");
            wrap(lines, width, "预期    " + optional(item.expectedSummary()), "ink");
            wrap(lines, width, "实测    " + optional(item.observedSummary()), "warn");
            wrap(lines, width, "原因    " + item.reasonCode(), "mid");
            wrap(lines, width, "资源    " + item.resourceKey().namespace() + " / " + item.resourceKey().canonicalId(), "mid");
            wrap(lines, width, "任务    " + item.taskId().value() + "    动作    " + item.actionId().value(), "dim");
        } else if (m.page == Page.TASKS) {
            TaskSnapshot task = m.tasks.get(m.index);
            wrap(lines, width, "状态    " + state(task.state()), "accent");
            wrap(lines, width, "摘要    " + optional(task.summary()), "ink");
            wrap(lines, width, "任务    " + task.taskId().value(), "mid");
            wrap(lines, width, "插件    " + task.pluginId(), "dim");
            task.currentStepId().ifPresent(step -> wrap(lines, width, "步骤    " + step.value(), "mid"));
            task.terminalReasonCode().ifPresent(code -> wrap(lines, width, "原因    " + code, "warn"));
        } else {
            ConsoleSlots.Entry entry = m.entries.get(m.index);
            wrap(lines, width, entry.title, "accent");
            wrap(lines, width, entry.key + "   " + entry.kind, "dim");
            for (String line : entry.lines) wrap(lines, width, line, "ink");
            int index = 0;
            for (String name : entry.actions.values()) lines.add(new Line(name, "info", "activate:" + index++));
        }
        int step = ui.line + 7;
        int perPage = Math.max(1, inside.h / step);
        int graphicPages = m.page == Page.PLUGINS
            ? content.pages(m.entries.get(m.index).panel.layout(), inside.above(20).below(18)) : 0;
        if (graphicPages > 0 || lines.size() > perPage) {
            perPage = Math.max(1, (inside.h - 20) / step);
            int last = graphicPages + (lines.size() - 1) / perPage;
            int page = Math.min(last, m.detailPage);
            PanelRect bar = inside.bottom(18);
            ui.button(bar.left(48), "上一页", page > 0 ? "detail:" + (page - 1) : null);
            ui.center(bar.pad(49, 0), "详情  " + (page + 1) + " / " + (last + 1), "dim");
            ui.button(bar.right(48), "下一页", page < last ? "detail:" + (page + 1) : null);
            inside = inside.above(20);
            if (page < graphicPages) {
                ui.label(inside.top(16), m.entries.get(m.index).title, "cyan");
                content.draw(ui, inside.below(18), page);
                return;
            }
        }
        int start = Math.min(m.detailPage - graphicPages, (lines.size() - 1) / perPage) * perPage;
        int visible = Math.min(perPage, lines.size() - start);
        int height = Math.min(30, inside.h / visible);
        for (int i = 0; i < visible; i++) {
            Line line = lines.get(start + i);
            PanelRect row = inside.below(i * height).top(height);
            if (line.action != null) ui.button(row.pad(0, 1), line.text, line.action, line.tone);
            else {
                if (i % 2 == 1) ui.fill(row, "plate");
                String color = "accent".equals(line.tone) ? "cyan" : "warn".equals(line.tone) ? "gold"
                    : "ink".equals(line.tone) ? "white" : "pale";
                ui.label(row.pad(1, 0), line.text, color);
            }
        }
    }

    private static String optional(String text) { return text.isEmpty() ? "未提供" : text; }

    static String state(TaskState state) {
        switch (state) {
            case QUEUED: return "排队中";
            case RUNNING: return "运行中";
            case PAUSED: return "已暂停";
            case WAITING: return "等待中";
            case RECONCILING: return "核对中";
            case SUCCEEDED: return "成功";
            case CANCELLED: return "已取消";
            default: return "失败";
        }
    }

    private void wrap(List<Line> output, int width, String value, String tone) {
        String text = PanelWidgets.plain(value);
        for (int start = 0; start < text.length();) {
            int end = ui.lineEnd(text, start, width);
            if (end == start) break;
            output.add(new Line(text.substring(start, end), tone, null));
            start = end;
        }
    }

    private static final class Line {
        final String text, tone, action;
        Line(String text, String tone, String action) {
            this.text = text;
            this.tone = tone;
            this.action = action;
        }
    }

    private static String location(UnresolvedRestriction item) {
        BlockPos3 p = item.location();
        return "维度 " + item.dimensionId().value() + "    X " + p.x() + "  Y " + p.y() + "  Z " + p.z();
    }

    static void dialog(PanelWidgets ui, ConsoleModel model, PanelRect veil) {
        boolean clear = "clear".equals(model.confirm);
        boolean cancel = "cancel".equals(model.confirm);
        PanelRect box = veil.center(Math.min(364, veil.w - 18), 146);
        ui.box(box, "shell", false);
        ui.fill(box.top(2), "warn");
        PanelRect inside = box.pad(9);
        ui.label(inside.top(20), clear ? "解除资源限制" : cancel ? "取消当前任务" : "复位急停", "warn");
        PanelRect details = inside.below(23).above(29);
        ui.box(details, "well", true);
        PanelRect text = details.pad(6);
        if (clear) {
            UnresolvedRestriction item = model.restrictions.get(model.index);
            ui.label(text.row(0, 4, 0), location(item), "ink");
            ui.label(text.row(1, 4, 0), "预期  " + optional(item.expectedSummary()), "mid");
            ui.label(text.row(2, 4, 0), "实测  " + optional(item.observedSummary()), "warn");
            ui.label(text.row(3, 4, 0), "请先在现场核对，解除后不会自动重试。", "dim");
        } else {
            ui.label(text.top(24), cancel ? model.tasks.get(model.index).taskId().value() : "复位不会重启已停止的任务。", "ink");
            ui.label(text.below(24), "待核对的资源仍会保持隔离。", "mid");
        }
        PanelRect controls = inside.bottom(23);
        ui.button(controls.column(0, 2, 4), "返回", "back");
        ui.button(controls.column(1, 2, 4), clear ? "已核对，解除限制" : cancel ? "确认取消" : "确认复位", "confirm", "warn");
    }
}
