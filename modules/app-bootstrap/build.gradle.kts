import com.gtnewhorizons.retrofuturagradle.mcp.GenSrgMappingsTask
import com.gtnewhorizons.retrofuturagradle.mcp.ReobfuscatedJar
import org.gradle.api.attributes.Category
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.attributes.Usage
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.jvm.tasks.Jar
import org.gradle.kotlin.dsl.support.serviceOf

plugins {
    id("com.gtnewhorizons.gtnhconvention")
}

val gtnhflowEnableCraftingPlugin = providers.gradleProperty("gtnhflowEnableCraftingPlugin").get().toBoolean()
val storageEnabled = providers.gradleProperty("gtnhflowEnableStoragePlugin").get().toBoolean()
sourceSets.main {
    java.srcDir(if (storageEnabled) "src/storage/java" else "src/noStorage/java")
    java.srcDir(if (gtnhflowEnableCraftingPlugin) "src/crafting/java" else "src/noCrafting/java")
}
if (storageEnabled) {
    sourceSets.test { java.srcDir("src/storageTest/java") }
}
if (gtnhflowEnableCraftingPlugin) {
    sourceSets.test { java.srcDir("src/craftingTest/java") }
}
val junitVersion = providers.gradleProperty("junitVersion").get()
val archunitVersion = providers.gradleProperty("archunitVersion").get()

val unimixinsVersion = providers.gradleProperty("unimixinsVersion").get()
val gtnhlibVersion = providers.gradleProperty("gtnhlibVersion").get()
val wailaVersion = providers.gradleProperty("wailaVersion").get()
val holoInventoryVersion = providers.gradleProperty("holoInventoryVersion").get()
val findItVersion = providers.gradleProperty("findItVersion").get()
val gt5uVersion = providers.gradleProperty("gt5uVersion").get()
val ae2Version = providers.gradleProperty("ae2Version").get()
val ae2fcVersion = providers.gradleProperty("ae2fcVersion").get()
val storageDrawersVersion = providers.gradleProperty("storageDrawersVersion").get()
val jabbaVersion = providers.gradleProperty("jabbaVersion").get()
val modularUiVersion = providers.gradleProperty("modularUiVersion").get()
val modularUi2Version = providers.gradleProperty("modularUi2Version").get()
val neiVersion = providers.gradleProperty("neiVersion").get()
val codeChickenCoreVersion = providers.gradleProperty("codeChickenCoreVersion").get()
val structureLibVersion = providers.gradleProperty("structureLibVersion").get()

// Export RFG's deobfuscated MC 1.7.10 + Forge + LWJGL compile classpath and MCP->SRG mappings
// for the game-touching subprojects (without creating any cyclic ProjectDependency on :app-bootstrap).
val rfgPatchedMcJar: Provider<RegularFile> = tasks.named<Jar>("packagePatchedMc").flatMap { it.archiveFile }
val rfgMcpToSrg: Provider<RegularFile> = tasks.named<GenSrgMappingsTask>("generateForgeSrgMappings")
    .flatMap { it.mcpToSrg }

extra["gtnhflowRfgMcClasspath"] = files(
    rfgPatchedMcJar,
    configurations.named("patchedMinecraft"),
    configurations.named("lwjgl2Classpath"),
)
extra["gtnhflowRfgMcpToSrg"] = rfgMcpToSrg

// Disambiguate Gradle 9 runtimeElements variants (classes vs resources vs jar) for RFG reobfJar.
// RFG registers reobfJarInputConfiguration during afterEvaluate, so match it lazily.
configurations.matching { it.name == "reobfJarInputConfiguration" }.configureEach {
    attributes {
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
}

// Non-transitive bundle configuration holding ONLY the enabled GTNH Flow subproject JARs
// so all enabled module classes and resources (including platform-mixins refmap) merge into
// :app-bootstrap's jar BEFORE RFG reobfJar runs.
val bundleModules = configurations.create("bundleModules") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
}

val enabledModules: List<String> = buildList {
    add(":platform-api-public")
    add(":platform-api-internal")
    add(":platform-runtime")
    add(":platform-perception")
    add(":platform-motor")
    add(":platform-diagnostics")
    add(":platform-ui")
    add(":platform-mixins")
    if (gtnhflowEnableCraftingPlugin) {
        add(":feature-crafting")
    }
    if (storageEnabled) add(":feature-storage")
}

dependencies {
    enabledModules.forEach { modulePath ->
        implementation(project(modulePath))
        bundleModules(project(modulePath))
    }

    // Complete compileOnly reference classpath for SpecialSource reobfJar remapping of merged subproject classes.
    compileOnly("io.github.legacymoddingmc:unimixins:$unimixinsVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:GTNHLib:$gtnhlibVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:waila:$wailaVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:HoloInventory:$holoInventoryVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:FindIt:$findItVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:GT5-Unofficial:$gt5uVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:Applied-Energistics-2-Unofficial:$ae2Version:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:AE2FluidCraft-Rework:$ae2fcVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:StorageDrawers:$storageDrawersVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:Jabba:$jabbaVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:ModularUI:$modularUiVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:ModularUI2:$modularUi2Version:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:NotEnoughItems:$neiVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:CodeChickenCore:$codeChickenCoreVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:StructureLib:$structureLibVersion:dev") { isTransitive = false }

    testImplementation(platform("org.junit:junit-bom:$junitVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("com.tngtech.archunit:archunit-junit5:$archunitVersion")
    // Vanilla GuiScreen initializes RenderItem even when no screen is drawn.
    testRuntimeOnly(files(configurations.named("lwjgl2Classpath")))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Merge all enabled subproject classes & resources (including platform-mixins refmap and mixin JSONs)
// into :app-bootstrap's dev jar prior to RFG's reobfJar task.
tasks.named<Jar>("jar") {
    // UniMixins must discover the early loader before Forge instantiates the regular @Mod.
    // The component manifests below are deliberately excluded from the merged archive.
    manifest {
        attributes(
            "FMLCorePlugin" to "com.gtnhflow.platform.mixins.GtnhFlowEarlyMixinLoader",
            "FMLCorePluginContainsFMLMod" to "true",
        )
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    val archiveOps = project.serviceOf<ArchiveOperations>()
    val bundleElements = bundleModules.elements
    from(bundleElements.map { jars ->
        jars.map { loc ->
            archiveOps.zipTree(loc.asFile).matching {
                exclude(
                    "META-INF/MANIFEST.MF",
                    "META-INF/*.SF",
                    "META-INF/*.DSA",
                    "META-INF/*.RSA",
                )
            }
        }
    })
}

// Feed any mixin-generated .srg mapping files from :platform-mixins into RFG's reobfJar task.
val mixinsGeneratedDir = rootProject.layout.projectDirectory.dir("modules/platform-mixins/build/generated/mixins")
tasks.named<ReobfuscatedJar>("reobfJar") {
    extraSrgFiles.from(
        fileTree(mixinsGeneratedDir) {
            include("*.srg")
        }.builtBy(":platform-mixins:compileJava"),
    )
}

tasks.named<Test>("test") {
    useJUnitPlatform()
    systemProperty("gtnhflow.craftingPluginEnabled", gtnhflowEnableCraftingPlugin.toString())
}
