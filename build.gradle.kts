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

/** The longest one test may run, on the JVM or in V8; the slowest takes about 40 s in V8 on a busy machine. */
val testTimeLimitSeconds = 60.0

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

    // V8 runs one test at a time and nothing can stop one, so a test that ran too long fails its task once the reports are in.
    tasks.withType<AbstractTestTask>().configureEach {
        val results = reports.junitXml.outputLocation
        val limit = testTimeLimitSeconds
        doLast {
            val slow = results.get().asFile.listFiles { file -> file.extension == "xml" }.orEmpty().flatMap { report ->
                val cases = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(report).getElementsByTagName("testcase")
                (0 until cases.length).map { cases.item(it).attributes }.mapNotNull { test ->
                    val seconds = test.getNamedItem("time")?.nodeValue?.toDoubleOrNull() ?: return@mapNotNull null
                    (seconds to "${test.getNamedItem("classname").nodeValue}.${test.getNamedItem("name").nodeValue}").takeIf { seconds > limit }
                }
            }.sortedByDescending { it.first }
            if (slow.isNotEmpty()) {
                throw GradleException(slow.joinToString("\n", "No test may run longer than ${limit}s:\n") { (seconds, test) -> "$test ran ${seconds}s" })
            }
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
