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
        testRuns.create("part9")
        testRuns.create("part10")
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

// The wasm suite runs as ten d8 processes, one after another, by how a test class's name begins, as wasmParts lists them
// (lower-case packages by their first letter); asking for the first runs all ten. One process runs its tests as one task,
// and the browser keeps whatever the kernel holds weakly (Weak) alive till its task ends: the whole suite as one task held
// every shape it read and ran out of d8's four gigabytes, as the app, whose every event is a task of its own, never does.
// D to F ran out with 260 classes and P to R with 245 (30 December): keep a part under about 200 classes.
fun letters(from: Char, to: Char) = (from..to).map(Char::toString)
fun caps(from: Char, to: Char) = letters(from, to) + letters(from.lowercaseChar(), to.lowercaseChar())
val wasmParts = mapOf(
    "wasmJsD8Test" to letters('A', 'B') + letters('a', 'c'),
    "wasmJsD8Part6Test" to letters('a', 'k').map { "C$it" },
    "wasmJsD8Part7Test" to letters('l', 'z').map { "C$it" },
    "wasmJsD8Part4Test" to caps('D', 'E') + caps('G', 'H'),
    "wasmJsD8Part9Test" to caps('F', 'F'),
    "wasmJsD8Part2Test" to caps('I', 'O'),
    "wasmJsD8Part3Test" to caps('P', 'Q') + letters('a', 'n').map { "R$it" } + "r",
    "wasmJsD8Part10Test" to letters('o', 'z').map { "R$it" },
    "wasmJsD8Part5Test" to caps('S', 'S'),
    "wasmJsD8Part8Test" to caps('T', 'Z'),
)
tasks.withType<KotlinJsTest>().configureEach {
    wasmParts[name]?.forEach { filter.includeTestsMatching("dittocad.kernel.$it*") }
}
val wasmOrder = wasmParts.keys.toList()
wasmOrder.zipWithNext().forEach { (before, after) -> tasks.named(after) { mustRunAfter(before) } }
tasks.named(wasmOrder.first()) { finalizedBy(wasmOrder.drop(1)) }
