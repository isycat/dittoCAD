import io.gitlab.arturbosch.detekt.Detekt
import io.gitlab.arturbosch.detekt.extensions.DetektExtension
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenEnvSpec
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenPlugin
import org.jetbrains.kotlin.gradle.targets.wasm.d8.D8EnvSpec
import org.jetbrains.kotlin.gradle.targets.wasm.d8.D8Plugin
import org.jlleitschuh.gradle.ktlint.KtlintExtension

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.launch4j) apply false
}

/** Every module's headless tests on the JVM: no graphics card, no window, fast enough to run on each change. */
val unitTests by tasks.registering {
    group = "verification"
    description = "Runs every module's unit tests on the JVM."
}

/** The common tests again, compiled to Wasm and run in V8, Chrome's JavaScript engine, on its own: no Node, npm or Yarn. */
val wasmTests by tasks.registering {
    group = "verification"
    description = "Runs the common modules' tests in Wasm on V8."
}

/** Tools Kotlin downloads for the build, kept in its own folder rather than the machine's Gradle home, as cardSTUDIO does. */
val tools = layout.buildDirectory.dir("tools")

/** ktlint and detekt across the build. */
val lint by tasks.registering {
    group = "verification"
    description = "Runs ktlint and detekt on every module."
}

val detektSources = listOf("commonMain", "commonTest", "jvmMain", "jvmTest", "wasmJsMain", "wasmJsTest", "main", "test")
    .map { "src/$it/kotlin" }

subprojects {
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    apply(plugin = "io.gitlab.arturbosch.detekt")

    configure<KtlintExtension> {
        version.set(rootProject.libs.versions.ktlint)
        coloredOutput.set(false)
    }
    configure<DetektExtension> {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
        source.from(detektSources)
    }
    // detekt must run on the Kotlin compiler it was built with.
    configurations.matching { it.name == "detekt" }.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin") {
                useVersion(io.gitlab.arturbosch.detekt.getSupportedKotlinVersion())
            }
        }
    }
    tasks.withType<Detekt>().configureEach { jvmTarget = "21" }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        maxHeapSize = "1g"
        maxParallelForks = 2
        testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }

    @OptIn(ExperimentalWasmDsl::class)
    plugins.withType<D8Plugin> { the<D8EnvSpec>().installationDirectory.set(tools.map { it.dir("d8") }) }

    @OptIn(ExperimentalWasmDsl::class)
    plugins.withType<BinaryenPlugin> { the<BinaryenEnvSpec>().installationDirectory.set(tools.map { it.dir("binaryen") }) }

    unitTests { dependsOn(tasks.withType<Test>().matching { it.name == "test" || it.name == "jvmTest" }) }
    wasmTests { dependsOn(tasks.matching { it.name == "wasmJsD8Test" }) }
    lint {
        dependsOn(tasks.matching { it.name == "ktlintCheck" })
        dependsOn(tasks.matching { it.name == "detekt" })
    }
}
