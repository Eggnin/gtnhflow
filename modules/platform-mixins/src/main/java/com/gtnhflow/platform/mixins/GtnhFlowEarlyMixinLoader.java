package com.gtnhflow.platform.mixins;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gtnewhorizon.gtnhmixins.IEarlyMixinLoader;

import cpw.mods.fml.relauncher.IFMLLoadingPlugin;

/**
 * UniMixins early mixin loader for GTNH Flow.
 *
 * <p>
 * Placed outside {@code com.gtnhflow.platform.mixins.early} so FML can load it before mixin
 * target packages are locked. All early mixins are strictly client-side and declared in the
 * {@code "client"} array of {@value #EARLY_MIXIN_CONFIG}; returning an empty common list prevents
 * client classes from loading on dedicated servers.
 */
@IFMLLoadingPlugin.Name("GTNHFlowEarlyMixinLoader")
@IFMLLoadingPlugin.MCVersion("1.7.10")
public final class GtnhFlowEarlyMixinLoader implements IFMLLoadingPlugin, IEarlyMixinLoader {

    public static final String EARLY_MIXIN_CONFIG = "mixins.gtnhflow.early.json";

    @Override
    public String getMixinConfig() {
        return EARLY_MIXIN_CONFIG;
    }

    @Override
    public List<String> getMixins(Set<String> loadedCoreMods) {
        return Collections.emptyList();
    }

    @Override
    public String[] getASMTransformerClass() {
        return new String[0];
    }

    @Override
    public String getModContainerClass() {
        return null;
    }

    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {
        // UniMixins handles early mixin configuration queuing; no FML data needed.
    }

    @Override
    public String getAccessTransformerClass() {
        return null;
    }
}
