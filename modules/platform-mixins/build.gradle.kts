import org.gradle.api.file.FileCollection
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.process.CommandLineArgumentProvider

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

val junitVersion = providers.gradleProperty("junitVersion").get()
val unimixinsVersion = providers.gradleProperty("unimixinsVersion").get()
val gtnhlibVersion = providers.gradleProperty("gtnhlibVersion").get()
val wailaVersion = providers.gradleProperty("wailaVersion").get()
val ae2Version = providers.gradleProperty("ae2Version").get()
val modularUiVersion = providers.gradleProperty("modularUiVersion").get()
val modularUi2Version = providers.gradleProperty("modularUi2Version").get()

val rfgMcClasspath = project(":app-bootstrap").extra["gtnhflowRfgMcClasspath"] as FileCollection
@Suppress("UNCHECKED_CAST")
val rfgMcpToSrg = project(":app-bootstrap").extra["gtnhflowRfgMcpToSrg"] as Provider<RegularFile>

val mixinGeneratedDir = layout.buildDirectory.dir("generated/mixins")
val mixinRefmapFile = mixinGeneratedDir.map { it.file("mixins.gtnhflow.refmap.json") }
val mixinSrgFile = mixinGeneratedDir.map { it.file("mixins.gtnhflow.srg") }

class MixinAnnotationProcessorArgs(
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    val reobfSrgFile: Provider<RegularFile>,
    @get:OutputFile
    val outRefMapFile: Provider<RegularFile>,
    @get:OutputFile
    val outSrgFile: Provider<RegularFile>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-AreobfSrgFile=${reobfSrgFile.get().asFile.absolutePath}",
        "-AoutRefMapFile=${outRefMapFile.get().asFile.absolutePath}",
        "-AoutSrgFile=${outSrgFile.get().asFile.absolutePath}",
        "-AdefaultObfuscationEnv=searge",
    )
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(8)
    options.encoding = "UTF-8"
}

tasks.named<JavaCompile>("compileJava") {
    options.compilerArgumentProviders.add(
        MixinAnnotationProcessorArgs(
            reobfSrgFile = rfgMcpToSrg,
            outRefMapFile = mixinRefmapFile,
            outSrgFile = mixinSrgFile,
        ),
    )
}

tasks.named<Jar>("jar") {
    from(mixinGeneratedDir) {
        include("*.refmap.json")
    }
}

dependencies {
    implementation(project(":platform-api-public"))
    implementation(project(":platform-api-internal"))

    // MC 1.7.10 / Forge + UniMixins + target mods compileOnly dependencies
    compileOnly(rfgMcClasspath)
    compileOnly("io.github.legacymoddingmc:unimixins:$unimixinsVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:GTNHLib:$gtnhlibVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:waila:$wailaVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:Applied-Energistics-2-Unofficial:$ae2Version:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:ModularUI:$modularUiVersion:dev") { isTransitive = false }
    compileOnly("com.github.GTNewHorizons:ModularUI2:$modularUi2Version:dev") { isTransitive = false }

    // UniMixins annotation processor stack (matches gtnhgradle MixinModule) for Stage 2 refmap/SRG generation
    annotationProcessor("io.github.legacymoddingmc:unimixins:$unimixinsVersion:dev")
    annotationProcessor("org.ow2.asm:asm-debug-all:5.0.4")
    annotationProcessor("com.google.guava:guava:24.1.1-jre")
    annotationProcessor("com.google.code.gson:gson:2.13.2")

    testImplementation(platform("org.junit:junit-bom:$junitVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation(rfgMcClasspath)
    testImplementation("io.github.legacymoddingmc:unimixins:$unimixinsVersion:dev") { isTransitive = false }
    testImplementation("com.github.GTNewHorizons:waila:$wailaVersion:dev") { isTransitive = false }
    testRuntimeOnly("com.github.GTNewHorizons:Applied-Energistics-2-Unofficial:$ae2Version:dev") { isTransitive = false }
    // Test the annotation processor outputs used by the merged artifact without running reobfJar.
    testRuntimeOnly(files(mixinGeneratedDir).builtBy(tasks.named("compileJava")))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
