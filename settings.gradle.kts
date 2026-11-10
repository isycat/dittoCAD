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

// kotl, the owner's Kotlin interpreter (a fork of Kotlite), runs Kotlin scripts in the app on every platform. It is a
// submodule built with this build, pinned at a commit of its dev branch: its coordinates resolve to the checkout.
check(file("kotl/settings.gradle.kts").isFile) { "kotl isn't checked out: run `git submodule update --init`" }
includeBuild("kotl") {
    dependencySubstitution {
        substitute(module("com.github.isycat.kotl:interpreter")).using(project(":interpreter"))
        substitute(module("com.github.isycat.kotl:stdlib")).using(project(":stdlib"))
    }
}

include(":dittocad-numbers")
include(":dittocad-kernel")
include(":dittocad-exchange")
include(":dittocad-exchange-worker")
include(":dittocad-code")
include(":dittocad-code-kotlin")
include(":dittocad-model")
include(":dittocad-constraints")
include(":dittocad-viewport")
include(":dittocad-ui")
include(":dittocad-desktop")
include(":dittocad-web")
include(":dittocad-bench")
