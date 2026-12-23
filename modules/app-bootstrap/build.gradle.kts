plugins {
    id("com.gtnewhorizons.gtnhconvention")
}

val gtnhflowEnableCraftingPlugin = providers.gradleProperty("gtnhflowEnableCraftingPlugin").get().toBoolean()
val junitVersion = providers.gradleProperty("junitVersion").get()
val archunitVersion = providers.gradleProperty("archunitVersion").get()

dependencies {
    implementation(project(":platform-api-public"))
    implementation(project(":platform-api-internal"))
    implementation(project(":platform-runtime"))
    implementation(project(":platform-perception"))
    implementation(project(":platform-motor"))
    implementation(project(":platform-diagnostics"))
    implementation(project(":platform-ui"))
    implementation(project(":platform-mixins"))

    if (gtnhflowEnableCraftingPlugin) {
        implementation(project(":feature-crafting"))
    }

    testImplementation(platform("org.junit:junit-bom:$junitVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("com.tngtech.archunit:archunit-junit5:$archunitVersion")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.named<Test>("test") {
    useJUnitPlatform()
}
