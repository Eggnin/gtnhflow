package com.gtnhflow.b01fixture.api.publicapi;

import java.io.File;

import net.minecraft.world.World;

import com.gtnhflow.b01fixture.api.internal.SampleRestrictedPort;

public final class ForbiddenApiViolations {

    public static final class ApiRefsMinecraft {

        World leakedWorld;
    }

    public static final class ApiRefsIo {

        File leakedFile;
    }

    public static final class ApiPublicLeaksInternal {

        SampleRestrictedPort leakedPort;
    }

    public static final class RecipeBusinessLeak {
    }

    public static final class BusinessMethodLeak {

        void startCraftingOrder() {}
    }

    public enum BusinessEnumLeak {
        CRAFT_ITEM
    }
}
