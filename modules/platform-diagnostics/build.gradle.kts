plugins {
    `java-library`
}

group = "com.gtnhflow"

repositories {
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

dependencies {
    // Diagnostics sees ONLY public contracts (specs/platform-core.md §6.1)
    implementation(project(":platform-api-public"))
    // Reuse Minecraft 1.7.10 runtime-compatible Gson for structured JSON serialization
    implementation("com.google.code.gson:gson:2.2.4")

    testImplementation(platform("org.junit:junit-bom:$junitVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
