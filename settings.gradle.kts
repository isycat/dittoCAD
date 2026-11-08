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
        // What compose-lib's components depend on beyond Maven Central, as cardSTUDIO resolves them.
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
        maven("https://jogamp.org/deployment/maven")
        maven("https://jitpack.io")
    }
}

// compose-lib, the owner's component library (the tabbed title bar among them), is a submodule built with this build,
// pinned to the commit cardSTUDIO uses: its published coordinate resolves to the checkout.
check(file("compose-lib/settings.gradle.kts").isFile) { "compose-lib isn't checked out: run `git submodule update --init`" }
includeBuild("compose-lib") {
    dependencySubstitution {
        substitute(module("com.github.isycat:compose-lib")).using(project(":"))
    }
}

include(":dittocad-kernel")
include(":dittocad-model")
include(":dittocad-constraints")
include(":dittocad-viewport")
include(":dittocad-ui")
include(":dittocad-desktop")
include(":dittocad-web")
include(":dittocad-bench")
