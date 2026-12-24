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
val modularUiVersion = providers.gradleProperty("modularUiVersion").get()
val neiVersion = providers.gradleProperty("neiVersion").get()
val modularUi2Version = providers.gradleProperty("modularUi2Version").get()

val rfgMcClasspath = project(":app-bootstrap").extra["gtnhflowRfgMcClasspath"] as FileCollection

dependencies {
    // UI shell sees ONLY public contracts — NEVER api-internal (specs/platform-core.md §6.1)
    implementation(project(":platform-api-public"))

    // MC 1.7.10 / Forge / LWJGL + UI libraries compileOnly dependencies
    compileOnly(rfgMcClasspath)
    compileOnly("com.github.GTNewHorizons:GTNHLib:$gtnhlibVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:ModularUI:$modularUiVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:ModularUI2:$modularUi2Version:dev") { isTransitive = false }

    compileOnly("com.github.GTNewHorizons:NotEnoughItems:$neiVersion:dev") { isTransitive = false }

    testImplementation(platform("org.junit:junit-bom:$junitVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation(rfgMcClasspath)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Keep the Java 8 adaptations with their license texts, independent of the optional source checkouts.
tasks.processResources {
    from("src/main/java") {
        include("com/gtnhflow/platform/ui/adapter/layout/*.java")
        include("com/gtnhflow/platform/ui/adapter/unigui/*.java")
        into("META-INF/gtnhflow/ui/sources")
    }
}

tasks.test {
    useJUnitPlatform()
}

// Exercise the merged development archive in a separate JVM. No project classes, test
// dependencies, upstream checkout or additional mod JAR may supply runtime widgets.
val mergedClient = project(":app-bootstrap").tasks.named<Jar>("jar").flatMap { it.archiveFile }
val verifyEmbeddedUi by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Check UI linkage and mod entry points in the single merged development JAR."
    mainClass.set("com.gtnhflow.platform.ui.EmbeddedUiCheck")
    classpath = files(sourceSets.test.get().output.classesDirs, mergedClient)
}

tasks.check { dependsOn(verifyEmbeddedUi) }
