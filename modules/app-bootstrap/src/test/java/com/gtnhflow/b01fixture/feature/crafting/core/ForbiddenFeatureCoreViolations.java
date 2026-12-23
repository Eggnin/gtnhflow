package com.gtnhflow.b01fixture.feature.crafting.core;

import com.gtnhflow.b01fixture.api.internal.SampleRestrictedPort;
import com.gtnhflow.b01fixture.feature.crafting.adapter.CraftingAdapterFixture;
import com.gtnhflow.b01fixture.feature.crafting.ui.CraftingUiFixture;

import gregtech.api.ThirdPartyModStub;

public final class ForbiddenFeatureCoreViolations {

    public static final class CoreRefsUi {

        CraftingUiFixture forbiddenUi;
    }

    public static final class CoreRefsAdapter {

        CraftingAdapterFixture forbiddenAdapter;
    }

    public static final class CoreRefsThirdParty {

        ThirdPartyModStub forbiddenThirdParty;
    }

    public static final class FeatureRefsInternalPort {

        SampleRestrictedPort forbiddenRestrictedPort;
    }
}
