rootProject.name = "dittoCAD"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        // Compose's AndroidX libraries are published only to Google's repository.
        google {
            content { includeGroupByRegex("""androidx\..*""") }
        }
    }
}

include(":dittocad-kernel")
include(":dittocad-model")
include(":dittocad-constraints")
include(":dittocad-viewport")
include(":dittocad-app")
include(":dittocad-bench")
