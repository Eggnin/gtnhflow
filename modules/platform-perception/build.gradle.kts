import org.gradle.api.file.FileCollection

plugins {
    `java-library`
}

evaluationDependsOn(":app-bootstrap")

group = "com.gtnhflow"

repositories {
    maven {
        name = "GTNH Maven"
        url = uri("https://nexus.gtnewhorizons.com/repository/public/")
    }
    mavenCentral()
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(8)
    options.encoding = "UTF-8"
}

val junitVersion = providers.gradleProperty("junitVersion").get()
val gtnhlibVersion = providers.gradleProperty("gtnhlibVersion").get()
val wailaVersion = providers.gradleProperty("wailaVersion").get()
val holoInventoryVersion = providers.gradleProperty("holoInventoryVersion").get()
val findItVersion = providers.gradleProperty("findItVersion").get()
val gt5uVersion = providers.gradleProperty("gt5uVersion").get()
val modularUiVersion = providers.gradleProperty("modularUiVersion").get()
val modularUi2Version = providers.gradleProperty("modularUi2Version").get()
val ae2Version = providers.gradleProperty("ae2Version").get()
val neiVersion = providers.gradleProperty("neiVersion").get()
val ae2fcVersion = providers.gradleProperty("ae2fcVersion").get()
val storageDrawersVersion = providers.gradleProperty("storageDrawersVersion").get()
val jabbaVersion = providers.gradleProperty("jabbaVersion").get()
val structureLibVersion = providers.gradleProperty("structureLibVersion").get()

val rfgMcClasspath = project(":app-bootstrap").extra["gtnhflowRfgMcClasspath"] as FileCollection

dependencies {
    implementation(project(":platform-api-public"))
    implementation(project(":platform-api-internal"))

    // MC 1.7.10 / Forge + perception adapter compileOnly dependencies (never leak out of adapter/)
    compileOnly(rfgMcClasspath)
    compileOnly("com.github.GTNewHorizons:GTNHLib:$gtnhlibVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:waila:$wailaVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:HoloInventory:$holoInventoryVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:FindIt:$findItVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:GT5-Unofficial:$gt5uVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:ModularUI:$modularUiVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:ModularUI2:$modularUi2Version:dev") { isTransitive = false }
    val ae2 = "com.github.GTNewHorizons:Applied-Energistics-2-Unofficial:$ae2Version:dev"
    compileOnly(ae2) { isTransitive = false }
    // GuiMEMonitorable inherits the NEI GUI handler interface.
    compileOnly("com.github.GTNewHorizons:NotEnoughItems:$neiVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:AE2FluidCraft-Rework:$ae2fcVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:StorageDrawers:$storageDrawersVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:Jabba:$jabbaVersion:dev") { isTransitive = false }
    // GTNH 2.9.2 ships JABBA's IDeepStorageUnit superinterface in EnderIO.
    compileOnly("com.github.GTNewHorizons:EnderIO:2.10.55:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:StructureLib:$structureLibVersion:dev") { isTransitive = false }

    testImplementation(platform("org.junit:junit-bom:$junitVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation(rfgMcClasspath)
    testImplementation("com.github.GTNewHorizons:waila:$wailaVersion:dev") { isTransitive = false }
    testImplementation(ae2) { isTransitive = false }
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
