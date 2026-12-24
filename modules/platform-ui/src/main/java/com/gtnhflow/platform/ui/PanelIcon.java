package com.gtnhflow.platform.ui;

/** Twelve-pixel sprites, rasterized as horizontal runs. No texture atlas or game resources. */
enum PanelIcon {
    FLOW(
        "..aaaaaaaa..", ".asssssssss.", "ass.......aa", "aa..sssss.aa",
        "aa..aaa.....", "aa..sssss...", "aa..aaa.....", "aa..aa....aa",
        "aa..aa...aaa", ".aa.....aaa.", "..aaaaaaaa..", "....aaaa...."),
    OVERVIEW(
        "............", "kkkkkkkkkkkk", "kwwwwwwwwwmk", "kmkkkkkkkkmk",
        "kmkciiiiikmk", "kmkwiiicikmk", "kmkwicccikmk", "kmkkkkkkkkmk",
        "kmmmmmmoommk", "kkkkkkkkkkkk", "..kk....kk..", "............"),
    MAP(
        "....k....k..", "..kwmkkkwmk.", "kwmmoowmmmkk", "kmooommccmmk",
        "kmoommmccook", "kmommakkcmok", "kmmmacakkmmk", "kmmmakakmmok",
        "koommammmook", "kommkkkkmmok", "kmkk....kkmk", "kk........kk"),
    TASKS(
        "....kkkk....", ".kkkmmmmkkk.", ".kawkkkkwak.", ".kawwwwwwak.",
        ".kaookkkwak.", ".kawwwwwwak.", ".kaaskkkwak.", ".kawwwkkkkk.",
        ".kawwwkccckk", ".kaaaakcccck", ".kkkkkkccckk", "......kkkkk."),
    RESTRICTIONS(
        "....kkkk....", "...kmwwmk...", "..kmk..kmk..", "..kwk..kmk..",
        ".kkkkkkkkkk.", ".kssssssssk.", ".kaaakkaaak.", ".kaaakkaaak.",
        ".kaaakkaaak.", ".kaaaaaaaak.", ".kmmmmmmmmk.", ".kkkkkkkkkk."),
    DIAGNOSTICS(
        "............", "kkkkkkkkkkkk", "kwwwwwwwwwmk", "kmkkkkkkkkmk",
        "kmk..o...kmk", "kmk.oo.o.kmk", "kmooo.oooomk", "kmk...o..kmk",
        "kmkkkkkkkkmk", "kmmmmmmmaamk", "kkkkkkkkkkkk", "............"),
    SETTINGS(
        "....kkkk....", ".kk.kwwk.kk.", "kwkkkmmkkkwk", "kmwwmmmmwmmk",
        ".kmwkkkkmmk.", "kkmkkaakkkmk", "kmkkkaakkmmk", ".kmmkkkkmmk.",
        "kmmwmmmmwmmk", "kmkkkmmkkkmk", ".kk.kmmk.kk.", "....kkkk...."),
    PLUGINS(
        "...kk..kk...", "...kw..kw...", "...km..km...", "..kkkkkkkk..",
        ".kwccccccmk.", ".kmmmmmmmmk.", "..kmmmmmmk..", "...kkkkkk...",
        "....kcck....", "....kmmk....", ".....kk.....", ".....kmkkkk."),
    STOP(
        "...kkkkkk...", ".kksssssskk.", ".krrrrrrrrk.", "ksrrkkkkrrrk",
        "ksrkkkkkkrrk", "ksrkkwwkkrrk", "krrkkwwkkrrk", "krrkkkkkkrrk",
        "krrrkkkkrrrk", ".krrrrrrrrk.", ".kkrrrrrrkk.", "...kkkkkk..."),
    LOGS(
        "............", ".kkkkk......", ".kssskkkkkk.", ".kaaaaaaaak.",
        ".kkkkkkkkkkk", ".ksssssssssk", ".kaaaaaaaakk", "kaaaaaaaaak.",
        "kaaaaaaaaak.", "kmmmmmmmmmk.", "kkkkkkkkkkk.", "............");

    private final String[] rows;

    PanelIcon(String... rows) {
        this.rows = rows;
    }

    void paint(PanelWidgets ui, PanelRect area) {
        int scale = Math.min(area.w, area.h) / 12;
        if (scale < 1) return;
        PanelRect box = area.center(12 * scale, 12 * scale);
        for (int y = 0; y < rows.length; y++) {
            String row = rows[y];
            for (int x = 0; x < row.length();) {
                char pixel = row.charAt(x);
                int start = x++;
                while (x < row.length() && pixel == row.charAt(x)) x++;
                if (pixel != '.') {
                    ui.canvas.fill(box.x + scale * start, box.y + scale * y,
                        scale * (x - start), scale, ui.color(token(pixel)));
                }
            }
        }
    }

    private static String token(char key) {
        switch (key) {
            case 'a': return "accent";
            case 's': return "shine";
            case 'o': return "ok";
            case 'm': return "steel";
            case 'w': return "ink";
            case 'r': return "bad";
            case 'i': return "edge";
            case 'c': return "info";
            default: return "rim";
        }
    }
}
