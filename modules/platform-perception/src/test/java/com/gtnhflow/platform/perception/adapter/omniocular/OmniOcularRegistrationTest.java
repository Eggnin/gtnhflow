package com.gtnhflow.platform.perception.adapter.omniocular;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import net.minecraft.block.Block;

import org.junit.jupiter.api.Test;

import mcp.mobius.waila.api.impl.ModuleRegistrar;

class OmniOcularRegistrationTest {

    @Test
    void realRegistrarInstallsOneClientProviderAndNoServerProvider() {
        ModuleRegistrar registry = ModuleRegistrar.instance();
        int before = registry.NBTDataProviders.size();
        try {
            OmniOcular display = new OmniOcular(null, null, message -> { throw new AssertionError(message); });
            TileEntityHandler.register(display);
            TileEntityHandler.register(display);
            assertEquals(1, registry.bodyBlockProviders.get(Block.class).stream()
                .filter(TileEntityHandler.class::isInstance).count());
            assertEquals(before, registry.NBTDataProviders.size());
            assertFalse(registry.NBTDataProviders.values().stream()
                .anyMatch(list -> list.stream().anyMatch(TileEntityHandler.class::isInstance)));
            assertNotNull(getClass().getResource("/META-INF/gtnhflow/omniocular/NOTICE.txt"));
            assertNotNull(getClass().getResource("/META-INF/gtnhflow/omniocular/LICENSE.txt"));
        } finally {
            if (registry.bodyBlockProviders.containsKey(Block.class)) {
                registry.bodyBlockProviders.get(Block.class).removeIf(TileEntityHandler.class::isInstance);
            }
        }
    }
}
