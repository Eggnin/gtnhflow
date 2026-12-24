package com.gtnhflow.platform.ui;

import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.platform.ui.ConsoleModel.Page;

/** One ordering for the icon rail and both directions of keyboard navigation. */
enum ConsoleTab {
    WORKBENCH(Page.OVERVIEW, PanelIcon.PRESS, "工作终端"),
    STORAGE(Page.STORAGE, PanelIcon.STORAGE, "仓库终端"),
    QUEUE(Page.TASKS, PanelIcon.TASKS, "任务队列"),
    DEVICES(Page.DEVICES, PanelIcon.DEVICE, "设备管理");

    final Page page;
    final PanelIcon icon;
    final String title;

    ConsoleTab(Page page, PanelIcon icon, String title) {
        this.page = page;
        this.icon = icon;
        this.title = title;
    }

    String help(ConsoleModel model) {
        if (this == WORKBENCH) {
            int nav = ConsoleRenderer.firstSlot(model, UiSlotKind.NAVIGATION);
            if (nav >= 0) return model.entries.get(nav).title;
        }
        return title;
    }

    static String cycle(Page current, boolean reverse) {
        ConsoleTab[] tabs = values();
        for (ConsoleTab tab : tabs) {
            if (current == tab.page) {
                int index = Math.floorMod(tab.ordinal() + (reverse ? -1 : 1), tabs.length);
                return "page:" + tabs[index].page.name();
            }
        }
        return "page:" + (reverse ? DEVICES : WORKBENCH).page.name();
    }
}
