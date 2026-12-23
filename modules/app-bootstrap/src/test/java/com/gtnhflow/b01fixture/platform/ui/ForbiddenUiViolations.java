package com.gtnhflow.b01fixture.platform.ui;

import com.gtnhflow.b01fixture.api.internal.SampleRestrictedPort;
import com.gtnhflow.b01fixture.feature.crafting.ui.CraftingUiFixture;

public final class ForbiddenUiViolations {

    public static final class UiRefsFeature {

        CraftingUiFixture forbiddenPlugin;
    }

    public static final class UiRefsInternalPort {

        SampleRestrictedPort forbiddenRestrictedPort;
    }
}
