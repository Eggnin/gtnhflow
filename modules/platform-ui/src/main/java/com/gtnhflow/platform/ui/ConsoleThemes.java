package com.gtnhflow.platform.ui;

import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnhflow.api.publicapi.ui.UiThemeTokens;

/** Opaque game palettes in the token order below, including inherited prototype colors. */
public final class ConsoleThemes {

    private static final String KEYS = "canvas shell panel well tile high edge faint ink mid dim "
        + "grid accent shine on ok warn bad info steel rim";
    private static final UiThemeTokens INDUSTRIAL = palette("industrial", 140,
        0x151a20, 0x363c43, 0x292e35, 0x11151b, 0x383f48, 0x464e59, 0x515864,
        0x2b313b, 0xf3f5f8, 0xd1d8de, 0xadb8c5, 0x30363e, 0xffac48, 0xffb573,
        0x21140a, 0x58d6a0, 0xffc160, 0xff7476, 0x77baff, 0x777e85, 0x090c11);
    private static final UiThemeTokens ALLOY = palette("alloy", 140,
        0xcbccd4, 0xcbccd4, 0xcbccd4, 0x9a9fb4, 0xadb0c4, 0xc4d4eb, 0x878fa5,
        0xafb2c1, 0x292839, 0x393848, 0x444359, 0xb3b6c6, 0x334a81, 0x30487f,
        0xffffff, 0x13513c, 0x76380c, 0x882138, 0x33477b, 0xcbccd4, 0x413f54);
    private static final UiThemeTokens CRYOGENIC = palette("cryogenic", 200,
        0x0a161f, 0x0f202c, 0x132531, 0x0b1923, 0x1a3140, 0x244351, 0x34505f,
        0x233b4b, 0xf3f5f8, 0xb1c9d6, 0x89a7b8, 0x234155, 0x53d9f5, 0x9eecff,
        0x08262c, 0x58d6a0, 0xffc160, 0xff7476, 0x77baff, 0x58768a, 0x090c11);
    private static final UiThemeTokens QUARTZ = palette("quartz", 140,
        0xe4e9ec, 0xf7f9fa, 0xfafbfc, 0xe9eef2, 0xffffff, 0xdfe6ec, 0xc0cbd4,
        0xdbe1e6, 0x172531, 0x3e5264, 0x586d7e, 0xbdcad2, 0x016e76, 0x0c8189,
        0xffffff, 0x0b8051, 0x9b5a05, 0xc23e48, 0x266dc1, 0xaeb8bd, 0x4c5564);

    private ConsoleThemes() {}

    // Neutral terminal chrome. The two modes share geometry; slot recesses have their own contrast.
    private static final UiThemeTokens WHITE = palette("terminal.day", 0,
        0xc6c6c6, 0xc6c6c6, 0xc6c6c6, 0xb8b8b8, 0xd6d6d6, 0xd6e5f1, 0x686868,
        0xbdbdbd, 0x171717, 0x262626, 0x393939, 0xc5c5c5, 0x22446b, 0x183855,
        0xffffff, 0x12492b, 0x603000, 0x791623, 0x193d61, 0x555555, 0x000000);
    private static final UiThemeTokens BLACK = palette("terminal.night", 0,
        0x252525, 0x4a4948, 0x343332, 0x222222, 0x494847, 0x474c55, 0x626160,
        0x363635, 0xffffff, 0xeeeeee, 0xd4d4d4, 0x303030, 0xffd15b, 0xffdf8d,
        0x231d10, 0x9cedba, 0xffdf91, 0xffabab, 0xb4d8ff, 0x777675, 0x111111);

    static UiThemeTokens terminal(boolean day) { return day ? WHITE : BLACK; }

    /** The inset display has its own contrast range, including on light frames. */
    static int resolve(UiThemeTokens theme, String token) {
        Integer override = theme.argbColors().get(token);
        if (override != null) return override;
        boolean light = "alloy".equals(theme.themeId()) || "quartz".equals(theme.themeId())
            || theme.themeId().endsWith(".day");
        switch (token) {
            case "light":
                if (theme == WHITE || theme == BLACK) return light ? 0xffffffff : 0xff595857;
                return light ? 0xfff2f2f2 : theme.colorOrDefault("edge", 0xff515864);
            case "shade":
                if (theme == WHITE || theme == BLACK) return light ? 0xff555555 : 0xff1d1d1d;
                return light ? 0xff737a92 : theme.colorOrDefault("rim", 0xff090c11);
            case "slot": return light ? 0xff8b8b8b : 0xff2c2c2c;
            case "lip": return 0xff373737;
            case "hover": return 0x68ffffff;
            case "stroke": return light ? 0xff373737 : 0xffbcbcbc;
            case "wire": return light ? 0xff575757 : 0xffcecece;
            case "selected": return light ? 0xffb5d1f0 : 0xff4e493c;
            case "countInk": return 0xffffffff;
            case "countShadow": return 0xff222222;
            case "screen": return 0xff1a2430;
            case "mesh": return 0xff334455;
            case "plate": return 0xff303f50;
            case "pale": return 0xffd2e2f1;
            case "muted": return 0xff93abc0;
            case "mint": return 0xff62dfa9;
            case "cyan": return 0xff6dc1ec;
            case "gold": return 0xffffba59;
            case "red": return 0xffb24645;
            case "white": return 0xfff8fcff;
            case "shadow": return 0x59000000;
            case "veil": return 0x9c040b13;
            case "scrim": return 0xcb040b13;
            default: return theme.colorOrDefault(token, 0xff808080);
        }
    }

    private static UiThemeTokens palette(String id, int duration, int... rgb) {
        Map<String, Integer> colors = new LinkedHashMap<>();
        int index = 0;
        for (String key : KEYS.split(" ")) {
            colors.put(key, 0xff000000 | rgb[index++]);
        }
        return new UiThemeTokens(id, colors, 1f, 1, 10, 1, duration);
    }

    public static UiThemeTokens byId(String id) {
        if ("alloy".equals(id)) return ALLOY;
        if ("cryogenic".equals(id)) return CRYOGENIC;
        if ("quartz".equals(id)) return QUARTZ;
        return INDUSTRIAL;
    }

    public static UiThemeTokens next(String id) {
        if ("industrial".equals(id)) return ALLOY;
        if ("alloy".equals(id)) return CRYOGENIC;
        if ("cryogenic".equals(id)) return QUARTZ;
        return INDUSTRIAL;
    }

    public static String label(String id) {
        if ("alloy".equals(id)) return "合金灰";
        if ("cryogenic".equals(id)) return "冷却蓝";
        if ("quartz".equals(id)) return "石英白";
        return "工业橙";
    }
}
