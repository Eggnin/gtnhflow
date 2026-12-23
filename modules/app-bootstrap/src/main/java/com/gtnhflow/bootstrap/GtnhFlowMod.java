package com.gtnhflow.bootstrap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;

/**
 * Minimal assembly entry point for GTNH Flow ({@code @Mod("gtnhflow")}).
 *
 * <p>
 * Stage 1 skeleton only: holds Forge lifecycle callbacks without business logic,
 * scheduling decisions, rendering, or any static global service locator.
 */
@Mod(
    modid = GtnhFlowMod.MOD_ID,
    name = GtnhFlowMod.MOD_NAME,
    version = Tags.VERSION,
    acceptedMinecraftVersions = "[1.7.10]",
    acceptableRemoteVersions = "*")
public final class GtnhFlowMod {

    public static final String MOD_ID = "gtnhflow";
    public static final String MOD_NAME = "GTNH Flow";

    private static final Logger LOG = LogManager.getLogger(MOD_ID);

    @Mod.EventHandler
    public void onPreInit(FMLPreInitializationEvent event) {
        LOG.info("GTNH Flow {} pre-initialization (skeleton bootstrap, zero plugins wired).", Tags.VERSION);
    }

    @Mod.EventHandler
    public void onInit(FMLInitializationEvent event) {
        LOG.info("GTNH Flow {} initialization.", Tags.VERSION);
    }

    @Mod.EventHandler
    public void onPostInit(FMLPostInitializationEvent event) {
        LOG.info("GTNH Flow {} post-initialization complete.", Tags.VERSION);
    }
}
