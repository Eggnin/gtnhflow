package com.gtnhflow.platform.ui;

import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnhflow.api.publicapi.ui.UiCommand;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.platform.ui.ConsoleModel.Page;

/** Only local widget IDs are parsed here. Slot dispatchers have no path to this router. */
final class ConsoleCommand {

    private static final UiEntryKey SOURCE = new UiEntryKey("platform", "console");

    static UiCommand parse(String id, long now) {
        if (id == null || id.length() > 48) return null;
        String[] parts = id.split(":", -1);
        Map<String, String> args = new LinkedHashMap<>();
        try {
            switch (parts[0]) {
                case "page":
                    if (parts.length != 2) return null;
                    args.put("page", Page.valueOf(parts[1]).name());
                    break;
                case "task": case "review": case "slice": case "select": case "entry": case "activate": case "detail":
                    if (parts.length != 2) return null;
                    int index = Integer.parseInt(parts[1]);
                    if (index < 0 || index > 1_000_000) return null;
                    args.put("index", Integer.toString(index));
                    break;
                case "palette":
                    if (parts.length != 2 || !ConsoleThemes.byId(parts[1]).themeId().equals(parts[1])) return null;
                    args.put("id", parts[1]);
                    break;
                case "split":
                    if (parts.length != 3 || !parts[1].matches("left|right|lower|west|east")) return null;
                    int ratio = Integer.parseInt(parts[2]);
                    if (ratio < 1 || ratio > 85) return null;
                    args.put("side", parts[1]);
                    args.put("ratio", Integer.toString(ratio));
                    break;
                case "cell":
                    if (parts.length != 3) return null;
                    int x = Integer.parseInt(parts[1]);
                    int z = Integer.parseInt(parts[2]);
                    if (x < -ConsoleModel.RADIUS || x > ConsoleModel.RADIUS
                        || z < -ConsoleModel.RADIUS || z > ConsoleModel.RADIUS) return null;
                    args.put("dx", Integer.toString(x));
                    args.put("dz", Integer.toString(z));
                    break;
                case "prev": case "next": case "up": case "down": case "left": case "right":
                case "above": case "below": case "center": case "pause": case "resume": case "cancel":
                case "clear": case "reset": case "confirm": case "back": case "stop": case "logs":
                case "theme": case "hud": case "close": case "links": case "lock": case "fill": case "defaults":
                    if (parts.length != 1) return null;
                    break;
                default: return null;
            }
        } catch (IllegalArgumentException invalidArgument) {
            return null;
        }
        return new UiCommand(SOURCE, parts[0], args, now);
    }

    private ConsoleCommand() {}
}
