package com.gtnhflow.b01fixture.platform.runtime;

import java.util.concurrent.atomic.AtomicReference;

import com.gtnhflow.b01fixture.feature.crafting.ui.CraftingUiFixture;

public final class ForbiddenRuntimeViolations {

    public static final class RuntimeRefsFeature {

        CraftingUiFixture forbiddenPlugin;
    }

    public static final class MutableGlobalLocator {

        public static Object globalServiceLocator;
    }

    public static final class AtomicFinalGlobalLocator {

        public static final AtomicReference<Object> GLOBAL_HOLDER = new AtomicReference<Object>();
    }
}
