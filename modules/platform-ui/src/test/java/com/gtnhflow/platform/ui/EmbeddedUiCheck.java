package com.gtnhflow.platform.ui;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.ui.*;

/** Runs with only test fixture classes and the actual client archive, without any game or UI library. */
public final class EmbeddedUiCheck implements PanelCanvas {
    private static final String ROOT = "com/gtnhflow/platform/ui/adapter/unigui/";
    private static final String META = "META-INF/gtnhflow/ui/";
    private static final String EARLY = "com.gtnhflow.platform.mixins.GtnhFlowEarlyMixinLoader";
    private static final String LATE = "com.gtnhflow.platform.mixins.GtnhFlowLateMixinLoader";
    private UiPanelModel model;
    private int commands, x, y;
    private final Set<String> labels = new HashSet<>();

    public static void main(String[] args) throws Exception {
        File client = new File(UiHost.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        require(client.isFile(), "Expected UiHost from a single JAR");
        try (JarFile jar = new JarFile(client)) {
            inspect(jar);
        }
        new EmbeddedUiCheck().mountAndDraw();
        System.out.println("Embedded UI verified in " + client.getName());
    }

    private static void inspect(JarFile jar) throws IOException {
        require(EARLY.equals(jar.getManifest().getMainAttributes().getValue("FMLCorePlugin")), "Core plugin");
        require(jar.getManifest().getMainAttributes().getValue("Class-Path") == null, "External class path");
        Set<String> names = new HashSet<>();
        Set<String> configs = new HashSet<>(Arrays.asList("mixins.gtnhflow.early.json",
            "mixins.gtnhflow.late.json", "mixins.gtnhflow.refmap.json"));
        int mods = 0, early = 0, late = 0, embedded = 0;
        for (Enumeration<JarEntry> entries = jar.entries(); entries.hasMoreElements();) {
            JarEntry entry = entries.nextElement();
            String name = entry.getName();
            require(names.add(name), "Duplicate " + name);
            require(!name.startsWith("dev/sixik/") && !name.startsWith("assets/unigui/")
                && !name.endsWith(".jar"), name);
            if (name.contains("mixin") && name.endsWith(".json")) require(configs.remove(name), name);
            if (!name.endsWith(".class")) continue;
            try (DataInputStream in = new DataInputStream(jar.getInputStream(entry))) {
                require(in.readInt() == 0xCAFEBABE, name);
                in.readUnsignedShort();
                require(in.readUnsignedShort() == 52, "Not Java 8: " + name);
                // JVM descriptors are ASCII in the class constant pool. Do not load Forge to inspect them.
                byte[] data = new byte[(int) entry.getSize() - 8];
                in.readFully(data);
                String constants = new String(data, java.nio.charset.StandardCharsets.ISO_8859_1);
                require(!constants.contains("dev/sixik/unigui/"), name);
                if (constants.contains("Lcpw/mods/fml/common/Mod;")) {
                    require(name.equals("com/gtnhflow/bootstrap/GtnhFlowMod.class"), name);
                    mods++;
                }
                if (constants.contains("IFMLLoadingPlugin") || constants.contains("IEarlyMixinLoader")) {
                    require(name.equals(EARLY.replace('.', '/') + ".class"), name);
                    early++;
                }
                if (constants.contains("ILateMixinLoader")) {
                    require(name.equals(LATE.replace('.', '/') + ".class"), name);
                    late++;
                }
                if (name.startsWith(ROOT)) {
                    String outer = name.split("[$.]")[0];
                    require(jar.getEntry(META + "sources/" + outer + ".java") != null, "Missing source " + name);
                    embedded++;
                }
            }
        }
        require(mods == 1 && early == 1 && late == 1 && configs.isEmpty(), "Flow entry points");
        require(names.contains("mcmod.info"), "Missing Flow metadata");
        require(names.contains(META + "UniGUI-LICENSE.txt") && names.contains(META + "NOTICE.txt"), "Notices");
        for (String type : Arrays.asList("Button", "Label", "ProgressBar", "SplitPanel", "VirtualListView",
            "FixedRowVirtualizer", "NodeGraph", "NodeGraphWires", "Viewport2D")) {
            require(names.contains(ROOT + type + ".class"), type);
        }
        System.out.println(embedded + " embedded classes, one Flow mod, one early and one late loader");
    }

    private void mountAndDraw() {
        TestUiServices services = new TestUiServices();
        UiHost host = services.host();
        UiEntryKey key = new UiEntryKey("sample", "view");
        host.registry().register(new UiSlotRegistration(key, UiSlotKind.NAVIGATION, "title", 0, (kit, sender) ->
            new UiViewHandle() {
                public UiEntryKey entryKey() { return key; }
                public UiPanelModel panel() { return model; }
                public void onCommand(UiCommand command) {
                    require(command.commandId().equals("choose"), "Changed command");
                    commands++;
                }
                public void onDispose() {}
            }));
        model = new UiPanelModel(new AsyncRequestVersion(1), Collections.emptyList(),
            Collections.singletonMap("choose", "Click"), UiLayout.grid(2, Collections.singletonList(UiCell.label("Grid"))));
        host.mount(key);
        PanelSurface surface = new PanelSurface(host, null); // No declared drop zones. Any source read fails this probe.
        surface.draw(this, 640, 360, 0, 0);
        require(labels.contains("Grid"), "Grid not rendered");
        host.dispatch("detail:1", host.model());
        surface.draw(this, 640, 360, 0, 0);
        require(labels.contains("Click"), "Button not rendered");
        surface.press(x, y, 0, false);
        surface.press(x, y, 0, false);
        require(commands == 1, "Expected one command");
        model = new UiPanelModel(new AsyncRequestVersion(2), Collections.emptyList(), Collections.emptyMap(),
            UiLayout.tree(UiLayout.Direction.DOWN, Arrays.asList(UiCell.label("Root"), UiCell.label("Leaf")), -1, 0));
        host.dispatch("detail:0", host.model());
        surface.draw(this, 640, 360, 0, 0);
        require(labels.contains("Root") && labels.contains("Leaf"), "Tree not rendered");
        host.unmount();
        labels.clear();
        surface.draw(this, 640, 360, 0, 0);
        require(labels.isEmpty(), "Unmounted view rendered");
    }

    public void fill(int x, int y, int w, int h, int color) {}
    public int width(String value) { return value.length() * 6; }
    public int lineHeight() { return 9; }
    public void text(String value, int x, int y, int color) {
        labels.add(value);
        if ("Click".equals(value)) {
            this.x = x;
            this.y = y;
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
