package com.gtnhflow.platform.mixins;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import com.gtnewhorizon.gtnhmixins.ILateMixinLoader;
import com.gtnewhorizon.gtnhmixins.LateMixin;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.relauncher.FMLLaunchHandler;
import cpw.mods.fml.relauncher.Side;

/**
 * UniMixins late mixin loader for optional target mods (currently WAILA).
 *
 * <p>
 * Placed outside {@code com.gtnhflow.platform.mixins.late} so Forge/UniMixins can load it safely.
 * When WAILA is absent or on a dedicated server, returns an empty list so startup remains cleanly
 * isolated (ACCEPTANCE.md B02).
 */
@LateMixin
public final class GtnhFlowLateMixinLoader implements ILateMixinLoader {

    public static final String LATE_MIXIN_CONFIG = "mixins.gtnhflow.late.json";
    public static final String WAILA_MOD_ID = "Waila";
    static final String WAILA_VERSION = "1.19.36";
    public static final String WAILA_TELEMETRY_MIXIN = "waila.MixinWailaMessage0x02TENBTData";

    @Override
    public String getMixinConfig() {
        return LATE_MIXIN_CONFIG;
    }

    @Override
    public List<String> getMixins(Set<String> loadedMods) {
        // UniMixins asks for this list before adding all optional mod jars to LaunchClassLoader.
        // Use the FML metadata already available at CONSTRUCTING, never load a WAILA class here.
        return selectMixins(loadedMods, FMLLaunchHandler.side() == Side.CLIENT,
            () -> Loader.instance().getIndexedModList().get(WAILA_MOD_ID).getVersion());
    }

    static List<String> selectMixins(Set<String> loadedMods, boolean clientSide, Supplier<String> version) {
        if (!clientSide || loadedMods == null || !loadedMods.contains(WAILA_MOD_ID)) {
            return Collections.emptyList();
        }
        try {
            if (WAILA_VERSION.equals(version.get())) {
                return Collections.singletonList(WAILA_TELEMETRY_MIXIN);
            }
            PlatformMixinHookBinding.warn("MIXIN_WAILA_VERSION 未验证的 WAILA 版本，保留原 HUD 行为");
        } catch (RuntimeException | LinkageError unavailable) {
            PlatformMixinHookBinding.warn("MIXIN_WAILA_METADATA 无法读取 WAILA 版本，保留原 HUD 行为");
        }
        return Collections.emptyList();
    }
}
