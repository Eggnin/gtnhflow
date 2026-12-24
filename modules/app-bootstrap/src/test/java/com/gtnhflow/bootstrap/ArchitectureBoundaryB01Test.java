package com.gtnhflow.bootstrap;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.b01fixture.api.publicapi.ForbiddenApiViolations;
import com.gtnhflow.b01fixture.cyclea.CycleA;
import com.gtnhflow.b01fixture.cycleb.CycleB;
import com.gtnhflow.b01fixture.feature.crafting.adapter.CraftingAdapterFixture;
import com.gtnhflow.b01fixture.feature.crafting.core.ForbiddenFeatureCoreViolations;
import com.gtnhflow.b01fixture.feature.other.CrossPluginViolation;
import com.gtnhflow.b01fixture.platform.mixins.MixinsRefFeature;
import com.gtnhflow.b01fixture.platform.motor.MotorRefsPerceptionImpl;
import com.gtnhflow.b01fixture.platform.runtime.ForbiddenRuntimeViolations;
import com.gtnhflow.b01fixture.platform.ui.ForbiddenUiViolations;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * B01 acceptance suite: verifies both the legal production codebase and every mandatory
 * forbidden-edge negative fixture (docs/ACCEPTANCE.md B01).
 */
final class ArchitectureBoundaryB01Test {

    private static final ArchitectureRulesSuite PRODUCTION_RULES = new ArchitectureRulesSuite("com.gtnhflow");
    private static final ArchitectureRulesSuite FIXTURE_RULES = new ArchitectureRulesSuite("com.gtnhflow.b01fixture");

    @Test
    void productionCodebaseSatisfiesAllArchitectureRules() {
        JavaClasses productionClasses = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.gtnhflow");

        Assertions.assertFalse(productionClasses.isEmpty(), "Expected production classes under com.gtnhflow");
        Assertions.assertTrue(
            productionClasses.contain("com.gtnhflow.api.publicapi.task.TaskKernel"),
            "Expected platform-api-public classes on verification classpath");
        Assertions.assertTrue(
            productionClasses.contain("com.gtnhflow.api.internal.motor.MotorService"),
            "Expected platform-api-internal classes on verification classpath");
        Assertions.assertTrue(
            productionClasses.contain("com.gtnhflow.bootstrap.GtnhFlowMod"),
            "Expected app-bootstrap entry class on verification classpath");

        PRODUCTION_RULES.checkAll(productionClasses);
    }

    @Test
    void negativeApiReferencingMinecraftFails() {
        JavaClasses bad = new ClassFileImporter().importClasses(ForbiddenApiViolations.ApiRefsMinecraft.class);
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.apiMustNotDependOnGameOrThirdPartyOrIo()
                .check(bad));
    }

    @Test
    void negativeApiReferencingIoFails() {
        JavaClasses bad = new ClassFileImporter().importClasses(ForbiddenApiViolations.ApiRefsIo.class);
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.apiMustNotDependOnGameOrThirdPartyOrIo()
                .check(bad));
    }

    @Test
    void negativeApiPublicLeakingInternalContractFails() {
        JavaClasses bad = new ClassFileImporter().importClasses(ForbiddenApiViolations.ApiPublicLeaksInternal.class);
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.apiPublicMustNotLeakInternalContracts()
                .check(bad));
    }

    @Test
    void negativePlatformBusinessVocabularyFails() {
        JavaClasses badClass = new ClassFileImporter().importClasses(ForbiddenApiViolations.RecipeBusinessLeak.class);
        JavaClasses badMethod = new ClassFileImporter().importClasses(ForbiddenApiViolations.BusinessMethodLeak.class);
        JavaClasses badEnum = new ClassFileImporter().importClasses(ForbiddenApiViolations.BusinessEnumLeak.class);
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.platformAndApiMustBeFreeOfBusinessVocabulary()
                .check(badClass));
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.platformAndApiMustBeFreeOfBusinessVocabulary()
                .check(badMethod));
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.platformAndApiMustBeFreeOfBusinessVocabulary()
                .check(badEnum));
    }

    @Test
    void negativeMotorReferencingPerceptionImplementationFails() {
        JavaClasses bad = new ClassFileImporter().importClasses(MotorRefsPerceptionImpl.class);
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.platformImplementationsMustBeMutuallyIsolated()
                .check(bad));
    }

    @Test
    void negativeRuntimeUiMixinsReferencingFeaturePluginFail() {
        JavaClasses badRuntime = new ClassFileImporter()
            .importClasses(ForbiddenRuntimeViolations.RuntimeRefsFeature.class);
        JavaClasses badUi = new ClassFileImporter().importClasses(ForbiddenUiViolations.UiRefsFeature.class);
        JavaClasses badMixins = new ClassFileImporter().importClasses(MixinsRefFeature.class);

        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.platformAndApiMustNotDependOnFeaturePlugins()
                .check(badRuntime));
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.platformAndApiMustNotDependOnFeaturePlugins()
                .check(badUi));
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.platformAndApiMustNotDependOnFeaturePlugins()
                .check(badMixins));
    }

    @Test
    void negativeCrossPluginReferenceFails() {
        JavaClasses bad = new ClassFileImporter().importClasses(CrossPluginViolation.class);
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.featurePluginsMustNotReferenceEachOther()
                .check(bad));
    }

    @Test
    void negativeFeatureCoreReferencingUiAdapterOrThirdPartyFail() {
        JavaClasses coreUi = new ClassFileImporter().importClasses(ForbiddenFeatureCoreViolations.CoreRefsUi.class);
        JavaClasses coreAdapter = new ClassFileImporter()
            .importClasses(ForbiddenFeatureCoreViolations.CoreRefsAdapter.class);
        JavaClasses coreThirdParty = new ClassFileImporter()
            .importClasses(ForbiddenFeatureCoreViolations.CoreRefsThirdParty.class);

        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.featureCoreMustNotDependOnUiAdapterGameOrThirdParty()
                .check(coreUi));
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.featureCoreMustNotDependOnUiAdapterGameOrThirdParty()
                .check(coreAdapter));
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.featureCoreMustNotDependOnUiAdapterGameOrThirdParty()
                .check(coreThirdParty));
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.thirdPartyModClassesMustNotEscapeAdaptersOrMixins()
                .check(coreThirdParty));

        // Positive control: third-party mod references ARE allowed inside adapter/
        JavaClasses adapterAllowed = new ClassFileImporter().importClasses(CraftingAdapterFixture.class);
        FIXTURE_RULES.thirdPartyModClassesMustNotEscapeAdaptersOrMixins()
            .check(adapterAllowed);
    }

    @Test
    void embeddedWidgetsMustStayInsideUiAdapters() {
        JavaClasses leak = new ClassFileImporter().importClasses(ForbiddenUiViolations.UiRefsEmbeddedWidget.class);
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.thirdPartyModClassesMustNotEscapeAdaptersOrMixins()
                .check(leak));
    }

    @Test
    void negativeFeatureOrUiTouchingInternalPortFail() {
        JavaClasses featureInternal = new ClassFileImporter()
            .importClasses(ForbiddenFeatureCoreViolations.FeatureRefsInternalPort.class);
        JavaClasses uiInternal = new ClassFileImporter().importClasses(ForbiddenUiViolations.UiRefsInternalPort.class);

        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.featureUiAndDiagnosticsMustNotTouchInternalContracts()
                .check(featureInternal));
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.featureUiAndDiagnosticsMustNotTouchInternalContracts()
                .check(uiInternal));
    }

    @Test
    void negativeMutableGlobalServiceLocatorFails() {
        JavaClasses badMutable = new ClassFileImporter()
            .importClasses(ForbiddenRuntimeViolations.MutableGlobalLocator.class);
        JavaClasses badAtomicFinal = new ClassFileImporter()
            .importClasses(ForbiddenRuntimeViolations.AtomicFinalGlobalLocator.class);
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.noStaticMutableGlobalServiceLocators()
                .check(badMutable));
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.noStaticMutableGlobalServiceLocators()
                .check(badAtomicFinal));
    }

    @Test
    void negativeCyclicDependencyFails() {
        JavaClasses bad = new ClassFileImporter().importClasses(CycleA.class, CycleB.class);
        Assertions.assertThrows(
            AssertionError.class,
            () -> FIXTURE_RULES.moduleSlicesMustBeFreeOfCycles()
                .check(bad));
    }
}
