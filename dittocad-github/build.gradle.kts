import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

// A project's files in a GitHub repository, worked on without git: GitHub's own requests, and the working copy they
// are read into and committed from. Common to the browser and every desktop, and it knows nothing of the interface.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
    jvm()

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        d8()
    }

    sourceSets {
        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:${libs.versions.kotlinx.coroutines.get()}")
            implementation(libs.kotlinx.serialization.json)
        }
        jvmMain.dependencies {
            implementation(libs.jna.platform)
        }
        // The stand-in for GitHub, which the interface's tests use as well.
        commonTest { kotlin.srcDir("src/standIn/kotlin") }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${libs.versions.kotlinx.coroutines.get()}")
        }
    }
}
