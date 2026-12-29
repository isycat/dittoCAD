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
        testRuns.create("part6")
        testRuns.create("part7")
        testRuns.create("part8")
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

// The wasm suite runs as eight d8 processes, one after another, by how a test class's name begins: A, B and the lower-case
// packages a to c; Ca to Ck; Cl to Cz; D to F; G to O; P to R; S; T to Z (lower-case packages among the last five by their
// first letter); asking for the first runs all eight. One process runs its tests as one task, and the browser keeps whatever the
// kernel holds weakly (Weak) alive till its task ends: the whole suite as one task held every shape it read and ran out of
// d8's four gigabytes, as the app, whose every event is a task of its own, never does. A to C as one process ran out too,
// after about 120 of its 300 classes, and S to Z after 260 of its 290 (29 December): keep a part under about 230 classes.
fun letters(from: Char, to: Char) = (from..to).map(Char::toString)
fun caps(from: Char, to: Char) = letters(from, to) + letters(from.lowercaseChar(), to.lowercaseChar())
val wasmParts = mapOf(
    "wasmJsD8Test" to letters('A', 'B') + letters('a', 'c'),
    "wasmJsD8Part6Test" to letters('a', 'k').map { "C$it" },
    "wasmJsD8Part7Test" to letters('l', 'z').map { "C$it" },
    "wasmJsD8Part4Test" to caps('D', 'F'),
    "wasmJsD8Part2Test" to caps('G', 'O'),
    "wasmJsD8Part3Test" to caps('P', 'R'),
    "wasmJsD8Part5Test" to caps('S', 'S'),
    "wasmJsD8Part8Test" to caps('T', 'Z'),
)
tasks.withType<KotlinJsTest>().configureEach {
    wasmParts[name]?.forEach { filter.includeTestsMatching("dittocad.kernel.$it*") }
}
val wasmOrder = wasmParts.keys.toList()
wasmOrder.zipWithNext().forEach { (before, after) -> tasks.named(after) { mustRunAfter(before) } }
tasks.named(wasmOrder.first()) { finalizedBy(wasmOrder.drop(1)) }
