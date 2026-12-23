import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
    jvm()

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        d8()
        testRuns.create("part2")
        testRuns.create("part3")
        testRuns.create("part4")
        testRuns.create("part5")
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":dittocad-numbers"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

// The wasm suite runs as five d8 processes, one after another, by the first letter of a test class's name, A to C, D to
// F, G to O, P to R and S to Z, the lower-case packages among them by theirs; asking for the first runs all five. One process runs its
// tests as one task, and the browser keeps whatever the kernel holds weakly (Weak) alive till its task ends: the whole
// suite as one task held every shape it read and ran out of d8's four gigabytes, as the app, whose every event is a
// task of its own, never does.
val wasmParts = mapOf(
    "wasmJsD8Test" to "ABCabc",
    "wasmJsD8Part4Test" to "DEFdef",
    "wasmJsD8Part2Test" to "GHIJKLMNOghijklmno",
    "wasmJsD8Part3Test" to "PQRpqr",
    "wasmJsD8Part5Test" to "STUVWXYZstuvwxyz",
)
tasks.withType<KotlinJsTest>().configureEach {
    wasmParts[name]?.forEach { filter.includeTestsMatching("dittocad.kernel.$it*") }
}
tasks.named("wasmJsD8Part4Test") { mustRunAfter("wasmJsD8Test") }
tasks.named("wasmJsD8Part2Test") { mustRunAfter("wasmJsD8Part4Test") }
tasks.named("wasmJsD8Part3Test") { mustRunAfter("wasmJsD8Part2Test") }
tasks.named("wasmJsD8Part5Test") { mustRunAfter("wasmJsD8Part3Test") }
tasks.named("wasmJsD8Test") { finalizedBy("wasmJsD8Part4Test", "wasmJsD8Part2Test", "wasmJsD8Part3Test", "wasmJsD8Part5Test") }
