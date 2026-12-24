pluginManagement {
    repositories {
        maven {
            // RetroFuturaGradle & GTNHGradle
            name = "GTNH Maven"
            url = uri("https://nexus.gtnewhorizons.com/repository/public/")
            mavenContent {
                includeGroup("com.gtnewhorizons")
                includeGroupByRegex("com\\.gtnewhorizons\\..+")
            }
        }
        gradlePluginPortal()
        mavenCentral()
        mavenLocal()
    }
}

plugins {
    id("com.gtnewhorizons.gtnhsettingsconvention") version "2.0.37"
}

gradle.beforeProject {
    buildscript {
        repositories {
            mavenCentral()
            gradlePluginPortal()
        }
    }
}

rootProject.name = "gtnhflow"

include(
    ":platform-api-public",
    ":platform-api-internal",
    ":platform-runtime",
    ":platform-perception",
    ":platform-motor",
    ":platform-diagnostics",
    ":platform-ui",
    ":platform-mixins",
    ":feature-crafting",
    ":feature-storage",
    ":app-bootstrap",
)

project(":platform-api-public").projectDir = file("modules/platform-api/api-public")
project(":platform-api-internal").projectDir = file("modules/platform-api/api-internal")
project(":platform-runtime").projectDir = file("modules/platform-runtime")
project(":platform-perception").projectDir = file("modules/platform-perception")
project(":platform-motor").projectDir = file("modules/platform-motor")
project(":platform-diagnostics").projectDir = file("modules/platform-diagnostics")
project(":platform-ui").projectDir = file("modules/platform-ui")
project(":platform-mixins").projectDir = file("modules/platform-mixins")
project(":feature-crafting").projectDir = file("modules/feature-crafting")
project(":feature-storage").projectDir = file("modules/feature-storage")
project(":app-bootstrap").projectDir = file("modules/app-bootstrap")
