package com.gtnhflow.bootstrap;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.EvaluationResult;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;

/**
 * Automated bytecode architecture rules enforcing ARCHITECTURE_RULES.md and
 * specs/platform-core.md §6 (B01).
 *
 * <p>
 * Parameterized by root package so the exact same rules verify both real production bytecode
 * ({@code com.gtnhflow}) and negative B01 fixture cases ({@code com.gtnhflow.b01fixture}).
 */
final class ArchitectureRulesSuite {

    private static final String[] GAME_AND_LWJGL_PACKAGES = { "net.minecraft..", "cpw.mods.fml..",
        "net.minecraftforge..", "org.lwjgl.." };

    private static final String[] IO_PACKAGES = { "java.io..", "java.nio.file..", "java.net.." };

    private static final String[] THIRD_PARTY_MOD_PACKAGES = { "gregtech..", "appeng..", "mcp.mobius.waila..",
        "codechicken..", "com.gtnewhorizons.modularui..", "com.jaquadro.minecraft.storagedrawers..",
        "net.dries007.holoInventory..", "com.gtnh.findit..", "dev.sixik.unigui..",
        "com.gtnhflow.platform.ui.adapter.unigui.." };

    private static final List<String> FORBIDDEN_PLATFORM_BUSINESS_TOKENS = Collections
        .unmodifiableList(Arrays.asList("recipe", "craft", "ingredient", "orevein", "mining", "farming", "beekeeping"));

    private static final List<String> FORBIDDEN_STATIC_MUTABLE_HOLDER_PREFIXES = Collections
        .unmodifiableList(Arrays.asList("java.util.concurrent.atomic.", "java.lang.ThreadLocal"));

    private static final List<String> FORBIDDEN_STATIC_MUTABLE_COLLECTION_TYPES = Collections.unmodifiableList(
        Arrays.asList(
            "java.util.Collection",
            "java.util.List",
            "java.util.Set",
            "java.util.Map",
            "java.util.Queue",
            "java.util.Deque",
            "java.util.concurrent.ConcurrentMap"));

    private final String root;

    ArchitectureRulesSuite(String rootPackage) {
        this.root = rootPackage;
    }

    ArchRule apiMustNotDependOnGameOrThirdPartyOrIo() {
        return ArchRuleDefinition.noClasses()
            .that()
            .resideInAPackage(root + ".api..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(concat(GAME_AND_LWJGL_PACKAGES, THIRD_PARTY_MOD_PACKAGES, IO_PACKAGES))
            .allowEmptyShould(true)
            .because("platform-api must remain pure contracts without Minecraft, third-party mod, or IO references");
    }

    ArchRule apiPublicMustNotLeakInternalContracts() {
        return ArchRuleDefinition.noClasses()
            .that()
            .resideInAPackage(root + ".api.publicapi..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage(root + ".api.internal..")
            .allowEmptyShould(true)
            .because("platform-api-public must never expose or depend on platform-api-internal restricted ports");
    }

    ArchRule platformAndApiMustNotDependOnFeaturePlugins() {
        return ArchRuleDefinition.noClasses()
            .that()
            .resideInAnyPackage(root + ".api..", root + ".platform..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage(root + ".feature..")
            .allowEmptyShould(true)
            .because("platform base layers and APIs must have zero knowledge of feature plugins");
    }

    ArchRule featureUiAndDiagnosticsMustNotTouchInternalContracts() {
        return ArchRuleDefinition.noClasses()
            .that()
            .resideInAnyPackage(root + ".feature..", root + ".platform.ui..", root + ".platform.diagnostics..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage(root + ".api.internal..")
            .allowEmptyShould(true)
            .because(
                "feature plugins, platform-ui, and platform-diagnostics must never access restricted api-internal ports");
    }

    ArchRule platformImplementationsMustBeMutuallyIsolated() {
        List<String> platformModules = Arrays.asList("runtime", "perception", "motor", "diagnostics", "ui", "mixins");

        return new CompositeRule(
            "platform implementation modules must not directly reference sibling implementations",
            buildSiblingIsolationRules(platformModules));
    }

    private Map<String, ArchRule> buildSiblingIsolationRules(List<String> platformModules) {
        Map<String, ArchRule> rules = new LinkedHashMap<String, ArchRule>();
        for (String module : platformModules) {
            String[] forbiddenSiblings = platformModules.stream()
                .filter(other -> !other.equals(module))
                .map(other -> root + ".platform." + other + "..")
                .toArray(String[]::new);
            rules.put(
                module,
                ArchRuleDefinition.noClasses()
                    .that()
                    .resideInAPackage(root + ".platform." + module + "..")
                    .should()
                    .dependOnClassesThat()
                    .resideInAnyPackage(forbiddenSiblings)
                    .allowEmptyShould(true)
                    .because("platform-" + module + " must collaborate strictly through platform-api contracts"));
        }
        return rules;
    }

    ArchRule featurePluginsMustNotReferenceEachOther() {
        return SlicesRuleDefinition.slices()
            .matching(root + ".feature.(*)..")
            .should()
            .notDependOnEachOther()
            .allowEmptyShould(true)
            .because("feature plugins must be peer-isolated with zero cross-plugin dependencies");
    }

    ArchRule featureCoreMustNotDependOnUiAdapterGameOrThirdParty() {
        return ArchRuleDefinition.noClasses()
            .that()
            .resideInAPackage(root + ".feature.*.core..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                concat(
                    new String[] { root + ".feature.*.ui..", root + ".feature.*.adapter.." },
                    GAME_AND_LWJGL_PACKAGES,
                    THIRD_PARTY_MOD_PACKAGES))
            .allowEmptyShould(true)
            .because(
                "feature plugin core/ must remain pure domain logic isolated from ui/, adapter/, Minecraft, and third-party mods");
    }

    ArchRule thirdPartyModClassesMustNotEscapeAdaptersOrMixins() {
        return ArchRuleDefinition.noClasses()
            .that()
            .resideInAPackage(root + "..")
            .and()
            .resideOutsideOfPackages(root + "..adapter..", root + ".platform.mixins..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(THIRD_PARTY_MOD_PACKAGES)
            .allowEmptyShould(true)
            .because("third-party mod class names must never escape adapter/ packages or platform-mixins");
    }

    ArchRule platformAndApiMustBeFreeOfBusinessVocabulary() {
        ArchCondition<JavaClass> haveNoBusinessVocabulary = new ArchCondition<JavaClass>(
            "not use domain-specific business vocabulary in platform/api classes, fields, enum constants, or methods") {

            @Override
            public void check(JavaClass item, ConditionEvents events) {
                checkToken(item, "class " + item.getName(), item.getSimpleName(), events);
                for (JavaField field : item.getFields()) {
                    if (!field.getModifiers()
                        .contains(JavaModifier.SYNTHETIC)) {
                        checkToken(item, "field " + field.getFullName(), field.getName(), events);
                    }
                }
                for (JavaMethod method : item.getMethods()) {
                    if (!method.getModifiers()
                        .contains(JavaModifier.SYNTHETIC)) {
                        checkToken(item, "method " + method.getFullName(), method.getName(), events);
                    }
                }
            }
        };

        return ArchRuleDefinition.classes()
            .that()
            .resideInAnyPackage(root + ".api..", root + ".platform..")
            .should(haveNoBusinessVocabulary)
            .allowEmptyShould(true)
            .because("ARCHITECTURE_RULES.md §1.1 forbids business domain contamination in platform-* and platform-api");
    }

    ArchRule noStaticMutableGlobalServiceLocators() {
        return ArchRuleDefinition.fields()
            .that()
            .areDeclaredInClassesThat()
            .resideInAPackage(root + "..")
            .and()
            .areStatic()
            .and()
            .doNotHaveModifier(JavaModifier.SYNTHETIC)
            .should(new ArchCondition<JavaField>("not hold mutable static state or global service locators") {

                @Override
                public void check(JavaField field, ConditionEvents events) {
                    if (!field.getModifiers()
                        .contains(JavaModifier.FINAL)) {
                        events.add(
                            SimpleConditionEvent.violated(
                                field,
                                field.getFullName()
                                    + " is a non-final static field (potential global service locator or shared mutable state)"));
                        return;
                    }
                    String rawTypeName = field.getRawType()
                        .getName();
                    for (String prefix : FORBIDDEN_STATIC_MUTABLE_HOLDER_PREFIXES) {
                        if (rawTypeName.startsWith(prefix)) {
                            events.add(
                                SimpleConditionEvent.violated(
                                    field,
                                    field.getFullName() + " is a static final mutable holder (" + rawTypeName + ")"));
                            return;
                        }
                    }
                    for (String collectionType : FORBIDDEN_STATIC_MUTABLE_COLLECTION_TYPES) {
                        if (field.getRawType()
                            .isAssignableTo(collectionType)) {
                            events.add(
                                SimpleConditionEvent.violated(
                                    field,
                                    field.getFullName() + " is a static collection/map holder ("
                                        + rawTypeName
                                        + ") that may act as a global registry or shared mutable state"));
                            return;
                        }
                    }
                }
            })
            .allowEmptyShould(true)
            .because(
                "ARCHITECTURE_RULES.md §2.1 forbids global static service locators and shared mutable static state");
    }

    ArchRule moduleSlicesMustBeFreeOfCycles() {
        return SlicesRuleDefinition.slices()
            .matching(root + ".(*)..")
            .should()
            .beFreeOfCycles()
            .allowEmptyShould(true)
            .because("dependency graph must be strictly acyclic");
    }

    void checkAll(JavaClasses classes) {
        apiMustNotDependOnGameOrThirdPartyOrIo().check(classes);
        apiPublicMustNotLeakInternalContracts().check(classes);
        platformAndApiMustNotDependOnFeaturePlugins().check(classes);
        featureUiAndDiagnosticsMustNotTouchInternalContracts().check(classes);
        platformImplementationsMustBeMutuallyIsolated().check(classes);
        featurePluginsMustNotReferenceEachOther().check(classes);
        featureCoreMustNotDependOnUiAdapterGameOrThirdParty().check(classes);
        thirdPartyModClassesMustNotEscapeAdaptersOrMixins().check(classes);
        platformAndApiMustBeFreeOfBusinessVocabulary().check(classes);
        noStaticMutableGlobalServiceLocators().check(classes);
        moduleSlicesMustBeFreeOfCycles().check(classes);
    }

    private static void checkToken(JavaClass owner, String targetLabel, String identifier, ConditionEvents events) {
        String lower = identifier.toLowerCase(Locale.ROOT);
        for (String token : FORBIDDEN_PLATFORM_BUSINESS_TOKENS) {
            if (lower.contains(token)) {
                events.add(
                    SimpleConditionEvent.violated(
                        owner,
                        targetLabel + " violates base-layer business neutrality (matched token '" + token + "')"));
            }
        }
    }

    private static String[] concat(String[]... arrays) {
        int total = 0;
        for (String[] a : arrays) {
            total += a.length;
        }
        String[] result = new String[total];
        int pos = 0;
        for (String[] a : arrays) {
            System.arraycopy(a, 0, result, pos, a.length);
            pos += a.length;
        }
        return result;
    }

    private static final class CompositeRule implements ArchRule {

        private final String description;
        private final Map<String, ArchRule> delegates;

        private CompositeRule(String description, Map<String, ArchRule> delegates) {
            this.description = description;
            this.delegates = delegates;
        }

        @Override
        public void check(JavaClasses classes) {
            for (ArchRule rule : delegates.values()) {
                rule.check(classes);
            }
        }

        @Override
        public ArchRule because(String reason) {
            return this;
        }

        @Override
        public ArchRule allowEmptyShould(boolean allowEmptyShould) {
            return this;
        }

        @Override
        public EvaluationResult evaluate(JavaClasses classes) {
            EvaluationResult last = null;
            for (ArchRule rule : delegates.values()) {
                last = rule.evaluate(classes);
                if (last.hasViolation()) {
                    return last;
                }
            }
            return last;
        }

        @Override
        public String getDescription() {
            return description;
        }

        @Override
        public ArchRule as(String newDescription) {
            return new CompositeRule(newDescription, delegates);
        }
    }
}
