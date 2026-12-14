import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// The wasm suite runs each test class in a d8 process of its own, one after another; asking for wasmJsD8Test runs them
// all. A d8 process runs its tests as one task, and the browser keeps whatever is held weakly (the kernel's Weak) alive
// till its task ends, so what the JVM lets go between tests piles up: the whole suite as one process ran out of d8's
// four gigabytes in whichever test ran late (EditsBesideLinksAndPlanesTest, 2026-12-13 and 12-14), and so did a fifth
// of it; EditedStepOnTest alone reaches 3 GB. A process starts in about half a second.
val wasmTestRuns: Map<String, String> = listOf("commonTest", "wasmJsTest").map { file("src/$it/kotlin") }.filter { it.isDirectory }
    .flatMap { folder -> folder.walkTopDown().filter { it.extension == "kt" }.toList() }.sortedBy { it.invariantSeparatorsPath }
    .map { it.readText() }.filter { "@Test" in it }
    .flatMap { text ->
        val inPackage = Regex("""^package ([\w.]+)""", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)
        Regex("""^(?:internal )?class (\w+)""", RegexOption.MULTILINE).findAll(text)
            .map { found -> found.groupValues[1] to listOfNotNull(inPackage, found.groupValues[1]).joinToString(".") }.toList()
    }
    .also { runs -> check(runs.map { it.first }.toSet().size == runs.size) { "two test classes share a name: ${runs.map { it.first }}" } }
    .toMap()

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
    jvm()

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        d8()
        wasmTestRuns.keys.drop(1).forEach { testRuns.create(it) }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":dittocad-kernel"))
            api(project(":dittocad-exchange"))
            implementation(project(":dittocad-constraints"))
            api(project(":dittocad-code"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.snakeyaml.engine.kmp)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(project(":dittocad-code-kotlin"))
        }
    }
}

val wasmTasks = wasmTestRuns.entries.mapIndexed { i, (run, testClass) ->
    (if (i == 0) "wasmJsD8Test" else "wasmJsD8${run.replaceFirstChar { it.uppercase() }}Test") to testClass
}.toMap()
tasks.withType<KotlinJsTest>().configureEach {
    wasmTasks[name]?.let { testClass ->
        filter.includeTestsMatching(testClass)
        filter.isFailOnNoMatchingTests = false
    }
}
wasmTasks.keys.zipWithNext { before, after -> tasks.named(after) { mustRunAfter(before) } }
tasks.named("wasmJsD8Test") { finalizedBy(wasmTasks.keys.drop(1)) }
