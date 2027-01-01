import dittocad.packing.CrateLicences
import io.gitlab.arturbosch.detekt.Detekt
import io.gitlab.arturbosch.detekt.extensions.DetektExtension
import org.gradle.api.internal.tasks.testing.filter.DefaultTestFilter
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenEnvSpec
import org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenPlugin
import org.jetbrains.kotlin.gradle.targets.wasm.d8.D8EnvSpec
import org.jetbrains.kotlin.gradle.targets.wasm.d8.D8Plugin
import org.gradle.process.ExecOperations
import org.jlleitschuh.gradle.ktlint.KtlintExtension
import java.io.OutputStream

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
 * How long a test runs before it is taken as hung, on the JVM, and how long a whole test task runs before it is: a guard
 * that fails loudly, naming the test, where a test would otherwise never end. It never decides a pass: a test's result
 * is its assertions on what it counted, never how long it took, and the guards stand far past any test's work.
 */
val testHungAfter: java.time.Duration = java.time.Duration.ofMinutes(30)
val testTaskHungAfter: java.time.Duration = java.time.Duration.ofHours(3)

/**
 * The JUnit tags of the probes, each run only when given what it measures: the property or environment variable that
 * gives it, by tag.
 */
val probeInputs = mapOf(
    "probe-assembly" to "assemblyFile",
    "probe-click" to "clickPart",
    "probe-sweep" to "DITTOCAD_SWEEP",
)

/** What the tests that read source files may read ([rules]): every module's, the build's and the tools', and the lists beside them. */
val ruledSources = files(
    subprojects.map { it.projectDir } + listOf("buildSrc", "tools").map(::file),
).asFileTree.matching {
    listOf("kt", "kts", "java", "cs", "ps1", "sh", "py", "psd1", "ftl").forEach { include("**/*.$it") }
    exclude("**/build/**", "**/node_modules/**", "**/.gradle/**", "**/.kotlin/**", "**/target/**")
} + files("docs/arbitrary-numbers.tsv")

/** The JUnit tag of the tests [apart] runs each in a JVM of its own. */
val aloneTag = "alone"

/**
 * Runs the test classes of [suite] tagged [aloneTag] after it, each class in a JVM of its own, and leaves them out of it.
 * A test that counts the bytes its thread allocates measures what the JIT made of the code it runs, and the tests run
 * before it in the same JVM change that: code they called with other kinds of curves and surfaces is compiled to
 * allocate where it did not, and a count measured at 95 bytes alone read 155 among the rest of the kernel's tests. Run
 * together in one JVM of their own, they still shift one another's: a dip search's count failed among the others.
 * Asked for with `--tests`, the suite's patterns pick among these too, and the run fails only where neither task found
 * a test. Every test source that reads a thread's allocated bytes carries the tag, or the run fails naming it.
 *
 * Each method is compiled as the test's thread asks for it, the thread waiting (-Xbatch), not on a compiler thread
 * beside it: compiled as it ran, a method allocated less from whichever call the compiler happened to finish by, and the
 * same edit, counted 252,000 bytes, fell to 245,800 at its 36th time in one run and never in another. Compiled in step,
 * two runs count the same bytes, edit for edit.
 */
fun Project.apart(suite: Test) {
    // The patterns of --tests, which Gradle keeps apart from those a build script sets.
    val asked = providers.provider { (suite.filter as DefaultTestFilter).commandLineIncludePatterns.toList() }
    val reports = listOf(suite.reports.junitXml.outputLocation) +
        listOf("Alone", "Rules").map { layout.buildDirectory.dir("test-results/${suite.name}$it") }
    val sources = listOf("jvmTest", "test").map { layout.projectDirectory.dir("src/$it/kotlin").asFile }
    val tag = aloneTag
    suite.useJUnitPlatform { excludeTags(tag) }
    suite.filter.isFailOnNoMatchingTests = false
    val alone = tasks.register<Test>("${suite.name}Alone") {
        description = "Runs the tests of ${suite.name} tagged $aloneTag, each class in a JVM of its own."
        group = "verification"
        testClassesDirs = suite.testClassesDirs
        classpath = suite.classpath
        javaLauncher.set(suite.javaLauncher)
        useJUnitPlatform { includeTags(tag) }
        forkEvery = 1
        systemProperties(suite.systemProperties)
        jvmArgs(suite.jvmArgs.orEmpty() + "-Xbatch")
        maxHeapSize = suite.maxHeapSize
        maxParallelForks = suite.maxParallelForks
        dependsOn(suite.dependsOn)
        filter.setExcludePatterns(*suite.filter.excludePatterns.toTypedArray())
        filter.isFailOnNoMatchingTests = false
        inputs.property("asked", asked)
        doFirst {
            val untagged = sources.filter(File::isDirectory).flatMap { it.walkTopDown().filter { file -> file.extension == "kt" } }
                .filter { file -> file.readText().let { "AllocatedBytes" in it && "@Tag(\"$tag\")" !in it && "@Alone" !in it } }
            if (untagged.isNotEmpty()) {
                throw GradleException(untagged.joinToString("\n", "These tests read allocated bytes but are not tagged \"$tag\":\n"))
            }
            filter.setIncludePatterns(*asked.get().toTypedArray())
            // Only the tagged classes are scanned: each class scanned is a JVM started, the rest found to run nothing.
            val tagged = sources.filter(File::isDirectory).flatMap { it.walkTopDown().filter { file -> file.extension == "kt" } }
                .map(File::readText).filter { "@Alone" in it || "@Tag(\"$tag\")" in it }
            setIncludes(
                tagged.flatMap { text ->
                    val dir = Regex("^package ([\\w.]+)", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.replace('.', '/')
                    Regex("^(?:internal |private )?class (\\w+)", RegexOption.MULTILINE).findAll(text).map { it.groupValues[1] }
                        .flatMap { name -> listOf("$dir/$name.class", "$dir/$name\$*.class") }.toList()
                }.ifEmpty { listOf("-") },
            )
        }
        doLast {
            val found = reports.map { it.get().asFile }.filter(File::isDirectory)
                .sumOf { dir -> dir.listFiles { file -> file.extension == "xml" }.orEmpty().sumOf { "<testcase".toRegex().findAll(it.readText()).count() } }
            if (asked.get().isNotEmpty() && found == 0) throw GradleException("No tests found for given includes: ${asked.get()}")
        }
    }
    suite.finalizedBy(alone)
}

/**
 * Runs the test classes of [suite] that read the repository's source files after it, and leaves them out of it. Such a
 * rule depends on files no module's classes hold, other modules' and other platforms' among them, so they are this task's
 * inputs: an edit to any of them runs the rules again, where the build cache would hand back their last result. Apart
 * from the suite, which an edit elsewhere leaves as it was. A test is known for a rule by naming Kotlin's file ending.
 */
fun Project.rules(suite: Test) {
    val asked = providers.provider { (suite.filter as DefaultTestFilter).commandLineIncludePatterns.toList() }
    val tag = aloneTag
    val named = Regex("\"\\.?kt\"")
    val found = files(listOf("jvmTest", "test").map { fileTree("src/$it/kotlin") { include("**/*.kt") } })
        .filter { named.containsMatchIn(it.readText()) }
    val classes = provider {
        found.files.sorted().flatMap { file ->
            val path = file.invariantSeparatorsPath.substringAfterLast("/kotlin/").removeSuffix(".kt")
            listOf("$path.class", "$path\$*.class")
        }
    }
    suite.doFirst { (this as Test).exclude(classes.get()) }
    val rules = tasks.register<Test>("${suite.name}Rules") {
        description = "Runs the tests of ${suite.name} that read the repository's source files."
        group = "verification"
        testClassesDirs = suite.testClassesDirs
        classpath = suite.classpath
        javaLauncher.set(suite.javaLauncher)
        useJUnitPlatform { excludeTags(tag) }
        systemProperties(suite.systemProperties)
        jvmArgs(suite.jvmArgs.orEmpty())
        maxHeapSize = suite.maxHeapSize
        maxParallelForks = 1
        dependsOn(suite.dependsOn)
        filter.setExcludePatterns(*suite.filter.excludePatterns.toTypedArray())
        filter.isFailOnNoMatchingTests = false
        inputs.property("asked", asked)
        inputs.files(ruledSources).withPropertyName("ruledSources").withPathSensitivity(PathSensitivity.RELATIVE)
        onlyIf("the module has such tests") { classes.get().isNotEmpty() }
        doFirst {
            filter.setIncludePatterns(*asked.get().toTypedArray())
            setIncludes(classes.get())
        }
    }
    suite.finalizedBy(rules)
    // The last of the three tasks to run says whether any found a test asked for.
    tasks.named("${suite.name}Alone") { mustRunAfter(rules) }
}

val detektSources = listOf("commonMain", "commonTest", "jvmMain", "jvmTest", "wasmJsMain", "wasmJsTest", "main", "test")
    .map { "src/$it/kotlin" }

// wgpu's native library, as kool's WebGPU backend loads it: wgpu4k extracts it into the first folder on
// java.library.path (the JDK's own bin) as it loads, so test JVMs running side by side would write the file another is
// loading. It is put once in build/native/wgpu, under the name wgpu4k looks for, and the test JVMs and the exe's runtime
// find it there. It is built from wgpu-native's source at the release wgpu4k's bindings were made for, with
// tools/wgpu-native's patches: wgpu-native's C API before v29 cannot ask wgpu for small GPU memory blocks, and its
// default blocks of 128 to 512 MB each held most of a small model's memory. Cargo (Rust) builds it once per machine,
// with the bindings to wgpu.h made ahead (tools/wgpu-native/README.md), so no machine needs libclang.
val wgpuNativeRelease = libs.versions.wgpu.native.get()
val wgpuNativeDir = layout.buildDirectory.dir("wgpu-native")
val wgpuNativePatches = fileTree("tools/wgpu-native") { include("*.patch") }
// Patches to wgpu itself, applied to its source at the tag wgpu-native builds with, which wgpu-native's own patch
// (patched-wgpu.patch) builds instead of the tag's.
val wgpuPatches = fileTree("tools/wgpu") { include("*.patch") }
// Cargo where rustup puts it, so no build depends on the PATH it was started with: -Pcargo, CARGO_HOME's bin, then
// ~/.cargo/bin; else the PATH's.
val cargoFound: String = run {
    val exe = if ("windows" in System.getProperty("os.name").lowercase()) "cargo.exe" else "cargo"
    val home = providers.environmentVariable("CARGO_HOME").orNull?.let(::File)
    listOfNotNull(providers.gradleProperty("cargo").orNull?.let(::File), home?.resolve("bin/$exe"))
        .plus(File(System.getProperty("user.home"), ".cargo/bin/$exe"))
        .firstOrNull(File::isFile)?.path ?: "cargo"
}
val cargoMissing: Boolean = cargoFound == "cargo" && providers.environmentVariable("PATH").orElse("").get()
    .split(File.pathSeparator).none { File(it, "cargo").isFile || File(it, "cargo.exe").isFile }
val wgpuNativeSource by tasks.registering {
    description = "Fetches wgpu-native's source at the pinned release and wgpu's at the tag it builds with, and applies tools/wgpu-native's and tools/wgpu's patches"
    val release = wgpuNativeRelease
    val patches = wgpuNativePatches
    val ownPatches = wgpuPatches
    val wgpu = wgpuNativeDir.map { it.dir("wgpu") }
    val bindings = layout.projectDirectory.dir("tools/wgpu-native/bindings")
    val source = wgpuNativeDir.map { it.dir("source") }
    val run = objects.newInstance<Runs>().exec
    val cargo = cargoFound
    val missing = cargoMissing
    inputs.property("release", release)
    inputs.files(patches)
    inputs.files(ownPatches)
    inputs.dir(bindings)
    outputs.dir(source)
    outputs.dir(wgpu)
    doFirst {
        if (!missing) return@doFirst
        throw GradleException(
            "No cargo found to build wgpu's native library: install Rust (https://rustup.rs), or name cargo with " +
                "-Pcargo=<path> or CARGO_HOME",
        )
    }
    doLast {
        val dir = source.get().asFile
        dir.deleteRecursively()
        run.exec {
            commandLine(
                "git", "-c", "advice.detachedHead=false", "clone", "--quiet", "--depth", "1", "--branch", release,
                "--recurse-submodules", "--shallow-submodules", "https://github.com/gfx-rs/wgpu-native", dir.path,
            )
        }
        // wgpu at the tag wgpu-native's own Cargo.toml names for it, read before its patches point it here.
        val tag = Regex("""git = "https://github.com/gfx-rs/wgpu"\s+tag = "([^"]+)"""").find(dir.resolve("Cargo.toml").readText())
            ?.groupValues?.get(1) ?: throw GradleException("wgpu-native $release names no tag of wgpu")
        val wgpuDir = wgpu.get().asFile
        wgpuDir.deleteRecursively()
        run.exec {
            commandLine(
                "git", "-c", "advice.detachedHead=false", "clone", "--quiet", "--depth", "1", "--branch", tag,
                "https://github.com/gfx-rs/wgpu", wgpuDir.path,
            )
        }
        ownPatches.files.sorted().forEach { patch -> run.exec { workingDir(wgpuDir); commandLine("git", "apply", patch.path) } }
        patches.files.sorted().forEach { patch -> run.exec { workingDir(dir); commandLine("git", "apply", patch.path) } }
        bindings.asFile.copyRecursively(dir.resolve("ffi/bindings"))
        // The lock file in line with the patches, as cargo would write it while it builds: the source then stays as this
        // task leaves it, and a later run does not fetch it again.
        run.exec {
            workingDir(dir)
            commandLine(cargo, "metadata", "--quiet", "--format-version", "1")
            standardOutput = OutputStream.nullOutputStream()
        }
    }
}
// The platform the app is built for: this machine's, or with -PtargetOs=windows Windows on x86-64 from another machine,
// as the cloud packs the Windows exe (tools/deploy/cloud-exe.sh). Its native libraries are built for it and shipped; a
// build made for another platform runs no tests.
val hostOs = System.getProperty("os.name").lowercase().let { os ->
    when {
        "windows" in os -> "windows"
        "mac" in os -> "mac"
        else -> "linux"
    }
}
val targetOs: String = providers.gradleProperty("targetOs").getOrElse(hostOs)
// Rust's target for a Windows library made elsewhere: MinGW's, whose linker (x86_64-w64-mingw32-gcc) Linux distributions
// package; MSVC's needs Microsoft's SDK.
val wgpuCrossTarget: String? = when (targetOs) {
    hostOs -> null
    "windows" -> "x86_64-pc-windows-gnu"
    else -> throw GradleException("-PtargetOs=$targetOs: only windows can be built from another platform")
}
val wgpuNativeBuild by tasks.registering(Exec::class) {
    description = "Builds wgpu's native library for the target platform from the patched source"
    val source = wgpuNativeDir.map { it.dir("source") }
    inputs.dir(source)
    // The patched wgpu it builds with as well: a patch to wgpu alone leaves wgpu-native's own source as it was.
    inputs.dir(wgpuNativeDir.map { it.dir("wgpu") })
    outputs.dir(wgpuNativeDir.map { it.dir(listOfNotNull("target", wgpuCrossTarget, "release").joinToString("/")) })
    dependsOn(wgpuNativeSource)
    workingDir(source)
    environment("CARGO_TARGET_DIR", wgpuNativeDir.get().dir("target").asFile.path)
    executable = cargoFound
    args(listOf("build", "--release", "--quiet", "--lib") + listOfNotNull(wgpuCrossTarget?.let { "--target=$it" }))
}
// The licences of the Rust libraries linked into it, for the app's About dialog.
val wgpuLicences by tasks.registering(CrateLicences::class) {
    description = "Writes the licences of the Rust libraries in wgpu's native library"
    dependsOn(wgpuNativeSource)
    title = "wgpu, with the Rust libraries in it"
    source = wgpuNativeDir.map { it.dir("source") }
    lock = wgpuNativeDir.map { it.file("source/Cargo.lock") }
    rust = layout.projectDirectory.file("config/licences/rust.txt")
    target = wgpuCrossTarget ?: run {
        val arch = if (System.getProperty("os.arch") == "aarch64") "aarch64" else "x86_64"
        when (targetOs) {
            "windows" -> "$arch-pc-windows-msvc"
            "mac" -> "$arch-apple-darwin"
            else -> "$arch-unknown-linux-gnu"
        }
    }
    cargo = cargoFound
    output = layout.buildDirectory.file("wgpu-licences/licences.txt")
}
// The target platform's library as cargo names it, and as wgpu4k looks for it: in its own jar's folder for the platform
// (where it extracts it from on Linux, every start) and on java.library.path (where it loads it from on Windows and
// macOS).
val wgpuPlatform = run {
    val arch = if (wgpuCrossTarget == null && System.getProperty("os.arch") == "aarch64") "aarch64" else "x86-64"
    val name = "WGPU-${libs.versions.wgpu.library.get()}"
    when (targetOs) {
        "windows" -> listOf("wgpu_native.dll", "win32-x86-64/WGPU.dll", "$name.dll")
        "mac" -> listOf("libwgpu_native.dylib", "darwin-$arch/libWGPU.dylib", "lib$name.dylib")
        else -> listOf("libwgpu_native.so", "linux-$arch/libWGPU.so", "lib$name.so")
    }
}
val wgpuLibrary by tasks.registering(Sync::class) {
    description = "Puts wgpu's native library for this machine where the test JVMs and the exe find it, as wgpu4k names it"
    val (built, _, file) = wgpuPlatform
    from(wgpuNativeBuild.map { it.outputs.files }) {
        include(built)
        rename { file }
    }
    into(layout.buildDirectory.dir("native/wgpu"))
}
/** The library in a jar laid out as wgpu4k's own: put ahead of wgpu4k's jar on a classpath, its copy is the one found. */
val wgpuLibraryJar by tasks.registering(Jar::class) {
    description = "Puts wgpu's native library for this machine in a jar laid out as wgpu4k's"
    val (built, resource, _) = wgpuPlatform
    from(wgpuNativeBuild.map { it.outputs.files }) {
        include(built)
        rename { resource.substringAfter('/') }
        into(resource.substringBefore('/'))
    }
    archiveFileName.set("wgpu-native.jar")
    destinationDirectory.set(layout.buildDirectory.dir("native"))
}
// Gradle's way to run a command from a task's action, which a task may keep where the configuration is cached.
interface Runs {
    @get:javax.inject.Inject
    val exec: ExecOperations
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

    // Probes measure a file or a sweep they are given and fail nothing (AssemblyProbe, ClickProbe and SweepProbe in the tests): they run only when given
    // it, never in the suite, where one given nothing would count as passed having done nothing.
    val notGiven = probeInputs.filterValues { !providers.gradleProperty(it).isPresent && !providers.environmentVariable(it).isPresent }.keys
    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        (options as org.gradle.api.tasks.testing.junitplatform.JUnitPlatformOptions).excludeTags(*notGiven.toTypedArray())
        maxHeapSize = "1g"
        // A test's temporary files go in the build's own folder, emptied as its tests start, never the system's
        // temporary folder, where nothing takes them away.
        val temporary = layout.buildDirectory.dir("tmp/$name-files").get().asFile
        systemProperty("java.io.tmpdir", temporary.path)
        // The toolkit asks which program runs, for the names of its own settings; the app says so as it starts.
        systemProperty("toolkit.product", "dittocad")
        // The JDK's own bin is searched before java.library.path, so a wgpu library left there (wgpu4k extracted its
        // own into it before the tests named build/native/wgpu) is loaded in place of the build's, and the tests run
        // another wgpu than the app's, without its counts of GPU memory.
        val wgpuName = wgpuPlatform.last()
        val launcher = javaLauncher
        val crossTarget = wgpuCrossTarget
        doFirst {
            if (crossTarget != null) throw GradleException("a build for $crossTarget (-PtargetOs) runs no tests here")
            temporary.deleteRecursively()
            temporary.mkdirs()
            val shadowing = launcher.get().metadata.installationPath.file("bin/$wgpuName").asFile
            if (shadowing.exists()) {
                throw GradleException("$shadowing would be loaded in place of the build's wgpu library: take it away")
            }
        }
        maxParallelForks = 2
        testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }

    // Tests that count the bytes their thread allocates run apart, each class in a JVM of its own ([apart]), and so do
    // those that read source files ([rules]).
    afterEvaluate {
        listOf("jvmTest", "test").mapNotNull { tasks.findByName(it) as? Test }.forEach {
            apart(it)
            rules(it)
        }
    }

    // The check before a push (-PlandingCheck, tools/check.sh) leaves the tests in config/daily-tests.txt to the daily full check.
    if (providers.gradleProperty("landingCheck").isPresent) {
        val dailyOnly = rootProject.file("config/daily-tests.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.trim().split(" ", limit = 2) }
        tasks.withType<AbstractTestTask>().configureEach {
            val task = name
            dailyOnly.filter { it[0] == task }.forEach { filter.excludeTestsMatching(it[1]) }
            filter.isFailOnNoMatchingTests = false
        }
    }

    // A test that never ends fails, named, instead of holding the build: on the JVM the test is interrupted where it waits,
    // and a task still running past its guard, as V8 running one test that never ends, is stopped.
    tasks.withType<Test>().configureEach {
        systemProperty("junit.jupiter.execution.timeout.default", "${testHungAfter.toMinutes()} m")
    }
    tasks.withType<AbstractTestTask>().configureEach { timeout.set(testTaskHungAfter) }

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
    // What the check before a push runs of one module when no browser code changed (tools/check.sh): lint and the JVM tests.
    tasks.register("jvmCheck") {
        group = "verification"
        description = "Lints this module and runs its tests on the JVM."
        dependsOn(tasks.matching { it.name in setOf("ktlintCheck", "detekt", "test", "jvmTest") })
    }
    // What the check before a push runs of one module (tools/check.sh): its lint and its tests, on the JVM and in V8.
    tasks.register("moduleCheck") {
        group = "verification"
        description = "Lints this module and runs its tests on the JVM and in V8."
        dependsOn(tasks.matching { it.name in setOf("ktlintCheck", "detekt", "test", "jvmTest", "wasmJsD8Test") })
    }
}

// Hosting the browser app on Firebase Hosting, without the Firebase CLI: see hosting/hosting.gradle.kts.
apply(from = "hosting/hosting.gradle.kts")
