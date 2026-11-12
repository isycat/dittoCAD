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

/** The slowest tests of the last unitTests or wasmTests, from every module's reports: printed, and kept in build/reports/slowest-tests.txt. */
val slowestTests by tasks.registering {
    group = "verification"
    description = "Lists the slowest tests from every module's last test reports."
    val results = subprojects.map { it.layout.buildDirectory.dir("test-results").get().asFile }
    val report = layout.buildDirectory.file("reports/slowest-tests.txt").get().asFile
    doLast {
        val times = results.flatMap { folder -> folder.walkTopDown().filter { it.isFile && it.extension == "xml" }.toList() }.flatMap { file ->
            val cases = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("testcase")
            (0 until cases.length).map { cases.item(it).attributes }.mapNotNull { test ->
                val seconds = test.getNamedItem("time")?.nodeValue?.toDoubleOrNull() ?: return@mapNotNull null
                seconds to "${file.parentFile.name} ${test.getNamedItem("classname").nodeValue}.${test.getNamedItem("name").nodeValue}"
            }
        }.sortedByDescending { it.first }
        val lines = times.map { (seconds, test) -> "%8.2f s  %s".format(seconds, test) }
        report.parentFile.mkdirs()
        report.writeText(lines.joinToString("\n", postfix = "\n"))
        logger.lifecycle(lines.take(15).joinToString("\n", "Slowest tests (all ${lines.size} in ${report.path}):\n"))
    }
}
unitTests { finalizedBy(slowestTests) }
wasmTests { finalizedBy(slowestTests) }

/** Tools Kotlin downloads for the build, kept in its own folder rather than the machine's Gradle home, as cardSTUDIO does. */
val tools = layout.buildDirectory.dir("tools")

/** ktlint and detekt across the build. */
val lint by tasks.registering {
    group = "verification"
    description = "Runs ktlint and detekt on every module."
}

/**
 * The longest one test may run, on the JVM or in V8. The slowest takes about 40 s in V8 on a quiet machine, but up to
 * 160 s while several checks share it, so the 60 s that catches a runaway test alone is scaled: by 5 unless
 * -PtestTimeScale= or DITTOCAD_TEST_TIME_SCALE says otherwise (1 on a quiet machine).
 */
val testTimeLimitSeconds = 60.0 *
    (providers.gradleProperty("testTimeScale").orElse(providers.environmentVariable("DITTOCAD_TEST_TIME_SCALE")).orNull?.toDouble() ?: 5.0)

val detektSources = listOf("commonMain", "commonTest", "jvmMain", "jvmTest", "wasmJsMain", "wasmJsTest", "main", "test")
    .map { "src/$it/kotlin" }

// wgpu's native library, as kool's WebGPU backend loads it: wgpu4k extracts it into the first folder on
// java.library.path (the JDK's own bin) as it loads, so test JVMs running side by side would write the file another is
// loading. It is extracted once here, under the name wgpu4k looks for, and the test JVMs and the exe's runtime find it.
val wgpuNative: Configuration by configurations.creating
dependencies { wgpuNative("io.ygdrasil:wgpu4k-native-jvm:${libs.versions.wgpu4k.native.get()}") }
// Gradle's own archive reader, which a task may keep where the configuration is cached; the script's zipTree may not.
interface Archives {
    @get:javax.inject.Inject
    val reader: ArchiveOperations
}
val archiveReader = objects.newInstance<Archives>().reader
val wgpuLibrary by tasks.registering(Sync::class) {
    description = "Extracts wgpu's native library for this machine, as wgpu4k names it"
    val archives = archiveReader
    val name = "WGPU-${libs.versions.wgpu.library.get()}"
    val os = System.getProperty("os.name").lowercase()
    val (folder, file) = when {
        "windows" in os -> "win32-x86-64" to "$name.dll"
        "mac" in os -> "darwin-${if (System.getProperty("os.arch") == "aarch64") "aarch64" else "x86-64"}" to "lib$name.dylib"
        else -> "linux-${if (System.getProperty("os.arch") == "aarch64") "aarch64" else "x86-64"}" to "lib$name.so"
    }
    from(wgpuNative.elements.map { jars -> jars.map { archives.zipTree(it) } }) {
        include("$folder/*")
        eachFile { path = file }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("native/wgpu"))
}

subprojects {
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    apply(plugin = "io.gitlab.arturbosch.detekt")

    // kool-core brings LWJGL's Vulkan bindings, memory allocator and shader compiler for its Vulkan backend, which
    // dittoCAD does not use (the model is drawn on WebGPU): none of them is compiled against, tested with or shipped.
    configurations.configureEach {
        listOf("lwjgl-vulkan", "lwjgl-vma", "lwjgl-shaderc").forEach { exclude(group = "org.lwjgl", module = it) }
    }

    configure<KtlintExtension> {
        version.set(rootProject.libs.versions.ktlint)
        coloredOutput.set(false)
    }
    configure<DetektExtension> {
        buildUponDefaultConfig = true
        parallel = true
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
    // detekt 1.23 reads class files no newer than JVM 22, the newest its Kotlin compiler knows; the code is compiled for 25.
    tasks.withType<Detekt>().configureEach { jvmTarget = "22" }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        maxHeapSize = "1g"
        maxParallelForks = 2
        testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }

    // The check before a push (-PlandingCheck, tools/check.ps1) leaves the tests in config/daily-tests.txt to the daily full check.
    if (providers.gradleProperty("landingCheck").isPresent) {
        val dailyOnly = rootProject.file("config/daily-tests.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.trim().split(" ", limit = 2) }
        tasks.withType<AbstractTestTask>().configureEach {
            val task = name
            dailyOnly.filter { it[0] == task }.forEach { filter.excludeTestsMatching(it[1]) }
            filter.isFailOnNoMatchingTests = false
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
    slowestTests { mustRunAfter(tasks.withType<AbstractTestTask>()) }
    // What the check before a push runs of one module when no browser code changed (tools/check.ps1): lint and the JVM tests.
    tasks.register("jvmCheck") {
        group = "verification"
        description = "Lints this module and runs its tests on the JVM."
        dependsOn(tasks.matching { it.name in setOf("ktlintCheck", "detekt", "test", "jvmTest") })
    }
    // What the check before a push runs of one module (tools/check.ps1): its lint and its tests, on the JVM and in V8.
    tasks.register("moduleCheck") {
        group = "verification"
        description = "Lints this module and runs its tests on the JVM and in V8."
        dependsOn(tasks.matching { it.name in setOf("ktlintCheck", "detekt", "test", "jvmTest", "wasmJsD8Test") })
    }
}

// Hosting the browser app on Firebase Hosting, without the Firebase CLI: see hosting/hosting.gradle.kts.
apply(from = "hosting/hosting.gradle.kts")
