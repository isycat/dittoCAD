rootProject.name = "dittoCAD"

pluginManagement {
    repositories {
        maven("https://repo.isycat.com") { content { includeGroupAndSubgroups("com.isycat") } }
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
        maven("https://repo.isycat.com") { content { includeGroupAndSubgroups("com.isycat") } }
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

// compose-lib, the reference component library (the tabbed title bar among them), is a submodule built with this build,
// pinned to the commit cardSTUDIO uses: its published coordinate resolves to the checkout.
check(file("compose-lib/settings.gradle.kts").isFile) { "compose-lib isn't checked out: run `git submodule update --init`" }

// A submodule checked out behind dev's pin builds against old code, and a merge committed with `git add -u` or
// `commit -a` then moves the pin back (it reverted dev's compose-lib, 2026-11-12). Such a checkout doesn't build.
fun git(vararg args: String): String = providers.exec {
    commandLine("git", *args)
    isIgnoreExitValue = true
}.standardOutput.asText.get().trim()
for (submodule in listOf("compose-lib", "kotl")) {
    val dev = git("rev-parse", "-q", "--verify", "origin/dev:$submodule").takeIf { it.isNotEmpty() } ?: continue
    val checkedOut = git("-C", submodule, "rev-parse", "HEAD")
    val behind = checkedOut != dev && providers.exec {
        commandLine("git", "-C", submodule, "merge-base", "--is-ancestor", checkedOut, dev)
        isIgnoreExitValue = true
    }.result.get().exitValue == 0
    check(!behind) { "$submodule is checked out at $checkedOut, behind dev's pin $dev: run `git submodule update --init $submodule`" }
}
includeBuild("compose-lib") {
    dependencySubstitution {
        substitute(module("com.github.isycat:compose-lib")).using(project(":"))
    }
}

// kotl, the reference Kotlin interpreter (a fork of Kotlite), runs Kotlin scripts in the app on every platform. It is a
// submodule built with this build, pinned at a commit of its dev branch: its coordinates resolve to the checkout.
check(file("kotl/settings.gradle.kts").isFile) { "kotl isn't checked out: run `git submodule update --init`" }
includeBuild("kotl") {
    dependencySubstitution {
        substitute(module("com.github.isycat.kotl:interpreter")).using(project(":interpreter"))
        substitute(module("com.github.isycat.kotl:stdlib")).using(project(":stdlib"))
    }
}

// kool, the engine the viewport's GPU renderer draws with, is a submodule built with this build, pinned at a commit of
// the reference fork (branch dittocad: headless rendering on WebGPU): its coordinates resolve to the checkout.
check(file("kool/settings.gradle.kts").isFile) { "kool isn't checked out: run `git submodule update --init`" }
includeBuild("kool") {
    dependencySubstitution {
        substitute(module("de.fabmax.kool:kool-core")).using(project(":kool-core"))
        substitute(module("de.fabmax.kool:kool-backend-wgpu4k")).using(project(":kool-backend-wgpu4k"))
    }
}

include(":dittocad-numbers")
include(":dittocad-kernel")
include(":dittocad-exchange")
include(":dittocad-exchange-worker")
include(":dittocad-code")
include(":dittocad-code-kotlin")
include(":dittocad-model")
include(":dittocad-drawing")
include(":dittocad-constraints")
include(":dittocad-viewport")
include(":dittocad-revision")
include(":dittocad-strings")
include(":dittocad-ui")
include(":dittocad-desktop")
include(":dittocad-web")
include(":dittocad-bench")
include(":dittocad-render")

