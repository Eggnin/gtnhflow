package com.gtnhflow.platform.mixins;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.gtnewhorizon.gtnhmixins.LateMixin;

final class MixinLoaderAndConfigTest {

    @Test
    void terminalReceiptRequiresThePinnedClientAndMod() {
        Set<String> ae = Collections.singleton("appliedenergistics2");
        Assertions.assertEquals(java.util.Arrays.asList("storage.MixinInventoryAction", "storage.MixinTerminalInventoryUpdate"),
            GtnhFlowLateMixinLoader.selectTerminal(ae, true, () -> "rv3-beta-1104-GTNH"));
        Assertions.assertTrue(GtnhFlowLateMixinLoader.selectTerminal(ae, true, () -> "unknown").isEmpty());
        Assertions.assertTrue(GtnhFlowLateMixinLoader.selectTerminal(ae, false, () -> { throw new AssertionError(); }).isEmpty());
        Assertions.assertTrue(GtnhFlowLateMixinLoader.selectTerminal(Collections.emptySet(), true,
            () -> { throw new AssertionError(); }).isEmpty());
    }

    @Test
    void earlyLoaderDeclaresClientConfigAndReturnsSafeDefaults() {
        GtnhFlowEarlyMixinLoader loader = new GtnhFlowEarlyMixinLoader();
        Assertions.assertEquals("mixins.gtnhflow.early.json", loader.getMixinConfig());
        Assertions.assertTrue(loader.getMixins(Collections.singleton("unimixins")).isEmpty());
        Assertions.assertEquals(0, loader.getASMTransformerClass().length);
        Assertions.assertNull(loader.getModContainerClass());
        Assertions.assertNull(loader.getSetupClass());
        Assertions.assertNull(loader.getAccessTransformerClass());
        loader.injectData(Collections.<String, Object>emptyMap());
    }

    @Test
    void lateLoaderSelectsWailaMixinOnlyOnClientWhenWailaPresent() {
        GtnhFlowLateMixinLoader loader = new GtnhFlowLateMixinLoader();
        Assertions.assertEquals("mixins.gtnhflow.late.json", loader.getMixinConfig());

        Set<String> withWaila = new HashSet<String>(Arrays.asList("Forge", "Waila", "gregtech"));
        Set<String> withoutWaila = new HashSet<String>(Arrays.asList("Forge", "gregtech"));

        List<String> clientWithWaila = GtnhFlowLateMixinLoader.selectMixins(withWaila, true, () -> "1.19.36");
        Assertions.assertEquals(
            Collections.singletonList("waila.MixinWailaMessage0x02TENBTData"),
            clientWithWaila);

        // Missing optional mod WAILA -> empty list (B02)
        Supplier<String> noLookup = () -> Assertions.fail("must not resolve optional mod");
        Assertions.assertTrue(GtnhFlowLateMixinLoader.selectMixins(withoutWaila, true, noLookup).isEmpty());
        Assertions.assertTrue(GtnhFlowLateMixinLoader.selectMixins(Collections.emptySet(), true, noLookup).isEmpty());
        Assertions.assertTrue(GtnhFlowLateMixinLoader.selectMixins(null, true, noLookup).isEmpty());

        // Dedicated server -> never loads client WAILA mixin even if WAILA is installed
        Assertions.assertTrue(GtnhFlowLateMixinLoader.selectMixins(withWaila, false, noLookup).isEmpty());
    }

    @Test
    void unknownOrInaccessibleWailaVersionSkipsOptionalMixin() {
        Set<String> mods = Collections.singleton("Waila");
        Assertions.assertTrue(GtnhFlowLateMixinLoader.selectMixins(mods, true, () -> "1.19.34").isEmpty());
        Assertions.assertTrue(GtnhFlowLateMixinLoader.selectMixins(mods, true, () -> null).isEmpty());
        Assertions.assertTrue(GtnhFlowLateMixinLoader.selectMixins(mods, true, () -> {
            throw new NoClassDefFoundError();
        }).isEmpty());
    }

    @Test
    void earlyAndLateMixinConfigResourcesExistAndMatchCompiledMixinClasses() throws Exception {
        assertConfig(new GtnhFlowEarlyMixinLoader().getMixinConfig(), GtnhFlowEarlyMixinLoader.class,
            "com.gtnhflow.platform.mixins.early", "MixinClientScreen", "MixinEntityClientPlayerMP",
            "MixinNetHandlerPlayClient");
        // Optional targets are queued dynamically and must never also appear in a static array.
        String late = "com.gtnhflow.platform.mixins.late";
        assertConfig(new GtnhFlowLateMixinLoader().getMixinConfig(), GtnhFlowLateMixinLoader.class, late);
        Assertions.assertTrue(GtnhFlowLateMixinLoader.class.isAnnotationPresent(LateMixin.class));
        Class.forName(late + "." + GtnhFlowLateMixinLoader.WAILA_TELEMETRY_MIXIN,
            false, getClass().getClassLoader());
    }

    private static void assertConfig(String resource, Class<?> loader, String pkg, String... client) throws Exception {
        Gson gson = new Gson();
        JsonObject json = gson.fromJson(readResource("/" + resource), JsonObject.class);
        Assertions.assertFalse(json.get("required").getAsBoolean());
        Assertions.assertEquals(pkg, json.get("package").getAsString());
        Assertions.assertEquals("mixins.gtnhflow.refmap.json", json.get("refmap").getAsString());
        Assertions.assertEquals(0, json.getAsJsonArray("mixins").size());
        Assertions.assertEquals(0, json.getAsJsonArray("server").size());
        Assertions.assertArrayEquals(client, gson.fromJson(json.get("client"), String[].class));
        Assertions.assertFalse(loader.getName().startsWith(pkg + "."));
        for (String name : client) {
            Class.forName(pkg + "." + name, false, loader.getClassLoader());
        }
    }

    static String readResource(String path) throws Exception {
        InputStream stream = MixinLoaderAndConfigTest.class.getResourceAsStream(path);
        Assertions.assertNotNull(stream, "Missing classpath resource: " + path);
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }
}
