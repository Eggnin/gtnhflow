package com.gtnhflow.platform.ui;

/** Shared prototype sprites (docs/ui-prototype/icons.js), plus connection and status symbols.
 * Sprite ink is independent of the text theme so light palettes retain dark outlines. */
enum PanelIcon {
    PRESS(
        "....................", "....................", "..kkkkkkkkkkkkkkkk..", "..kwwwwlllllllsssk..",
        "..klllllllllllsssk..", "..kssggsssggsssggk..", "..kssggsssggsssggk..", "..kssggsssggsssggk..",
        "..kkkkkkkkkkkkkkkk..", "....kk..kmmk..kk....", "....kk..kmmk..kk....", "....kk..kkkk..kk....",
        "....kk.gyyygg.kk....", "....kkaggggggakk....", "....kkaaaaaaaakk....", ".kkkkkkkkkkkkkkkkkk.",
        ".klllllllllllllmmmk.", ".kmmmmmmmmmmmmmmmmk.", ".kkkkkkkkkkkkkkkkkk.", "...................."),
    DEVICE(
        "....................", "....................", ".kkkkkkkkkkkkkkkkkk.", ".kwwwwwwwwwwwwwwllk.",
        ".klmmmmmmmmmmmmmmmk.", ".klmkkkkkkkkkkkkmmk.", ".klmkcccccccbbbkmmk.", ".klmkbbbbbbbbbbkmmk.",
        ".klmkbwwbcccccbkmmk.", ".klmkbwwbbbbbbbkmmk.", ".klmkbwwbcccbbbkmmk.", ".klmkbbbbbbbbbbkmmk.",
        ".klmkkkkkkkkkkkkmmk.", ".klmmmmmmmmmmmmmmmk.", ".klmkkkkkkkmmtttmmk.", ".klskkkkkkksstttssk.",
        ".klsssssssssssssssk.", ".kkkkkkkkkkkkkkkkkk.", "...kkk........kkk...", "...................."),
    TASKS(
        "....................", "......kkkkkkkk......", "..kkkkkmllllmkkkkk..", "..kaaakmmmmmmkaaak..",
        "..kawwkmmmmmmkwwak..", "..kawwkkkkkkkkwwak..", "..kawwwwwwwwwwwwak..", "..kawttwsssssswwak..",
        "..kawttwsssssswwak..", "..kawwwwwwwwwwwwak..", "..kawwwwwwwwwwwwak..", "..kawggwssssswwwak..",
        "..kawggwsssskkkwak..", "..kawwwwwwwwkckkkk..", "..kawwwwwwwwkccckkk.", "..kawmmmmmmmkccccck.",
        "..kawwwwwwwwkccckkk.", "..kaaaaaaaaakckkkk..", "..kkkkkkkkkkkkkkkk..", "...................."),
    PLUGINS(
        "................", "....kk....kk....", "....kwk..kwk....", "....klk..klk....",
        "..kkkkkkkkkkkk..", "..kwllllllllmk..", "..kmkkkkkkkkmk..", "..kmbcccccbbmk..",
        "..kmbbbbbbbsmk..", "...kmmmmmmmsk...", "....ksggggsk....", ".....kkmmkk.....",
        "......kllk......", "......kssk..kk..", ".......kkkkkkk..", "................"),
    PAUSE(
        "....................", "......kkkkkkkk......", "......rrrrrrrr......", "...kkkhhhhhhhhkkk...",
        "...kffhhhhhhhhffk...", "...kffffffffffffk...", ".krrffkkkkkkkkffrrk.", ".krrffkwwkkwwkffrrk.",
        ".krrffkwwkkwwkffrrk.", ".krrffkwwkkwwkffrrk.", ".krrffkwwkkwwkffrrk.", ".krrffkwwkkwwkffrrk.",
        ".krrffkwwkkwwkffrrk.", ".krrffkkkkkkkkffrrk.", "...kffffffffffffk...", "...krrrrrrrrrrrrk...",
        "...kkkrrrrrrrrkkk...", "......rrrrrrrr......", "......kkkkkkkk......", "...................."),
    RESTRICTIONS(
        "....................", "........kkkk........", "........kkkk........", "........kggk........",
        "......kkkggkkk......", "......kggggggk......", "......kggkkggk......", "......kggkkggk......",
        "....kkkggkkggkkk....", "....kggggkkggggk....", "....kggggkkggggk....", "....kggggkkggggk....",
        "..kkkggggggggggkkk..", "..kggggggkkggggggk..", "..kgyyyyykkyyyyygk..", ".kkgyyyyyyyyyyyygkk.",
        ".kkkkkkkkkkkkkkkkkk.", ".kkkkkkkkkkkkkkkkkk.", "....................", "...................."),
    SAFE(
        ".......kk.......", "....kkkttkkk....", ".kkkttttttttkkk.", ".ktwwwwwwwwwttk.",
        ".ktwttttttttttk.", ".ktwtttttttwwtk.", ".kttttttttwwttk.", ".kttwwtttwwtttk.",
        "..kttwwtwwtttk..", "..ktttwwwttttk..", "...ktttwttttk...", "....kttttttk....",
        ".....kttttk.....", "......kttk......", ".......kk.......", "................"),
    STORAGE(
        "....................", "....................", "....................", ".kkkkkkkkkkkkkkkkkk.",
        ".kyyyyyyyyyyyyyyyyk.", ".kggggggggggggggggk.", ".kgaggggggggggggagk.", ".kgagggkkkkkkgggagk.",
        ".kkkkkkkwwwwkkkkkkk.", ".kkkkkkklsslkkkkkkk.", ".kgaaaaklsslkaaaagk.", ".kmagggkllllkgggamk.",
        ".kmagggkkkkkkgggamk.", ".kmaggggggggggggamk.", ".kmaaaaaaaaaaaaaamk.", ".kmaaaaaaaaaaaaaamk.",
        ".kkkkkkkkkkkkkkkkkk.", ".kkkkkkkkkkkkkkkkkk.", "...kkk........kkk...", "...................."),
    LOGS(
        "................", "................", ".kkkkkkk........", ".kyyyyykkkkkkkk.",
        ".kggggggggggggk.", ".kakkkkkkkkkkkk.", ".kakwwwwwwwwkkk.", ".kaklllllllkgyk.",
        ".kkkkkkkkkkkygk.", ".kyyyyyyyyyyygk.", ".kggggggggggggk.", ".kggggggggggggk.",
        ".kaaaaaaaaaaaak.", ".kkkkkkkkkkkkkk.", "................", "................"),
    DIAGNOSTICS(
        "....................", "....................", ".kkkkkkkkkkkkkkkkkk.", ".kwwwwwwwwwwwwwwllk.",
        ".klmkkkkkkkkkkkkmmk.", ".klmksssssssssskmmk.", ".klmkswwwwwwwsskmmk.", ".klmkswwwwwwwsskmmk.",
        ".klmksssssssssskmmk.", ".klmksssssssssskmmk.", ".klmkscccccsssskmmk.", ".klmksssssssssskmmk.",
        ".klmkscccccccsskmmk.", ".klmksssssssssskmmk.", ".klmksssssssssskmmk.", ".klskkkkkkkkkkkkssk.",
        ".klsssssssssssssssk.", ".kkkkkkkkkkkkkkkkkk.", "....................", "...................."),
    SETTINGS(
        "....................", "........kkkk........", "........kkkk........", "....kk..kkkk..kk....",
        "...kkkkkkkkkkkkkk...", "...kkkkkwwwwkkkkk...", "....kkllwwwwllkk....", "....kkllwwwwllkk....",
        ".kkkkkllssssllkkkkk.", ".kkkkkllssssllkkkkk.", ".kkkkkllssssllkkkkk.", ".kkkkkllssssllkkkkk.",
        "....kkllwwwwllkk....", "....kkllwwwwllkk....", "...kkkkkwwwwkkkkk...", "...kkkkkkkkkkkkkk...",
        "....kk..kkkk..kk....", "........kkkk........", "........kkkk........", "...................."),
    LOCK(
        "....................", ".......kkkkkk.......", ".......kwwwwk.......", ".....kkkkkkkkkk.....",
        ".....kwk....kkk.....", ".....kwk....kkk.....", ".....kwk....kkk.....", ".....kwk....kkk.....",
        "...kkkkkkkkkkkkkk...", "...kyyyyyyyyyyyyk...", "...kyyyyyyyyyyyyk...", "...kggggkkkkggggk...",
        "...kggggkkkkggggk...", "...kggggkkkkggggk...", "...kgggggkkgggggk...", "...kgggggkkgggggk...",
        "...kggggggggggggk...", "...kkkkkkkkkkkkkk...", "...kkkkkkkkkkkkkk...", "...................."),
    UNLOCK(
        "....................", ".......kkkkkk.......", ".......kwwwwk.......", ".....kkkkkkkkkk.....",
        ".....kwk....kkk.....", ".....kwk....kkk.....", ".....kwk............", ".....kwk............",
        "...kkkkkkkkkkkkkk...", "...kwwwwwwwwwwwwk...", "...kwwwwwwwwwwwwk...", "...kllllkkkkllllk...",
        "...kllllkkkkllllk...", "...kllllkkkkllllk...", "...klllllkklllllk...", "...klllllkklllllk...",
        "...kllllllllllllk...", "...kkkkkkkkkkkkkk...", "...kkkkkkkkkkkkkk...", "...................."),
    FILL(
        "....................", "....................", "lkk..............lkk", "lkk..............lkk",
        "lkk..............lkk", "lkk.....k..k.....lkk", "lkk.....k..k.....lkk", "lkk...kkk..kkk...lkk",
        "lkk...kkk..kkk...lkk", "lkk.kkkkkkkkkkkk.lkk", "lkk.kkkkkkkkkkkk.lkk", "lkk...kkk..kkk...lkk",
        "lkk...kkk..kkk...lkk", "lkk.....k..k.....lkk", "lkk.....k..k.....lkk", "lkk..............lkk",
        "lkk..............lkk", "lkk..............lkk", "....................", "...................."),
    SHORTCUT(
        "....................", "....................", "..kkkkkkkkkkkkkk....", "..kcccccccccccck....",
        "..kcbbbbbbbbbbck....", "..kcbbbbbbbbbbck....", "..kcbbkkkkkkbbck....", "..kcbbkwwwwkbbck....",
        "..kcbbkwwwwkbbck....", "..kcbbkwwwwkkkkk....", "..kcbbkwwwwkyggk....", "..kcbbkkkkkkyggk....",
        "..kcbbbbkkkkyggkkkk.", "..kcbbbbkyyyygggggk.", "..kccccckgggygggggk.", "..kkkkkkkkkkgggkkkk.",
        "...........kgggk....", "...........kgggk....", "...........kkkkk....", "...................."),
    SOLID(
        ".....kk.....", "...kkwwkk...", "..kwwwwwwk..", "kkwwllllllkk",
        "klkkllllkkmk", "klmlkkkkmsmk", "klmmlmksmsmk", "klmmmlksmsmk",
        "kkllmlkssmkk", "..kkmlkskk..", "....kkkk....", "............"),
    FLUID(
        ".....kk.....", ".....kwk....", "....kwwk....", "...kwccck...",
        "...kwccck...", "..kwccccck..", "..kwccccbk..", "..kcccbbbk..",
        "..kcbbbbbk..", "...kbbbbk...", "....kkkk....", "............");

    private final String[] rows;

    PanelIcon(String... rows) {
        this.rows = rows;
    }

    void paint(PanelWidgets ui, PanelRect area) {
        int size = Math.min(Math.min(area.w, area.h), 32);
        if (size < 6) return;
        PanelRect square = area.center(size, size);
        for (int y = 0; y < size; y++) {
            String row = rows[source(y, size)];
            for (int x = 0; x < size;) {
                int start = x;
                char pixel = row.charAt(source(x++, size));
                while (x < size && row.charAt(source(x, size)) == pixel) x++;
                if (pixel != '.') ui.canvas.fill(square.x + start, square.y + y, x - start, 1, ink(pixel));
            }
        }
    }

    private int source(int pixel, int size) {
        return (2 * pixel + 1) * rows.length / (2 * size);
    }

    private static int ink(char key) {
        switch (key) {
            case 'k': return 0xff212333;
            case 's': return 0xff424b65;
            case 'm': return 0xff76849b;
            case 'l': return 0xffa9c0d4;
            case 'w': return 0xffe6f4ff;
            case 'b': return 0xff226598;
            case 'c': return 0xff51d5ec;
            case 'a': return 0xffc0742a;
            case 'g': return 0xffffb845;
            case 'y': return 0xfffff2a0;
            case 'r': return 0xffa52836;
            case 'f': return 0xfff45143;
            case 'h': return 0xffffb79c;
            case 't': return 0xff42b697;
            default: throw new IllegalStateException("Invalid sprite");
        }
    }
}
