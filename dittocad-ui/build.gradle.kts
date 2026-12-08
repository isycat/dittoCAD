import com.isycat.fluent.codegen.FluentMode
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

// The interface, common to every platform: the desktop (dittocad-desktop) and the browser each wrap it thinly.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    id("com.isycat.fluent") version "0.2.0"
}

// Every word the interface shows comes from src/fluent/strings/<language>/*.ftl; English is the reference, and a message
// a language lacks shows in English.
fluent {
    bundles.register("strings") {
        packageName.set("dittocad.ui.l10n")
        locale.set("en")
        mode.set(FluentMode.SWAPPABLE)
        useIsolating.set(false)
    }
}

// The revision this build is made from, written into the code of every platform's build alike: the commit's short hash and
// its time in UTC, and a plus where the worktree has edits not committed. Empty where there is no git to ask.
fun git(vararg args: String): Provider<String> = providers
    .exec {
        commandLine("git", *args)
        environment("TZ", "UTC")
        isIgnoreExitValue = true
    }.standardOutput.asText
    .map { it.trim() }

val revisionLabel = providers.provider {
    runCatching {
        val hash = git("rev-parse", "--short=8", "HEAD").get()
        val time = git("show", "-s", "--format=%cd", "--date=format-local:%Y-%m-%d %H:%M", "HEAD").get()
        val edited = if (git("status", "--porcelain", "--untracked-files=no").get().isEmpty()) "" else "+"
        if (hash.isEmpty()) "" else "$hash$edited · $time UTC"
    }.getOrDefault("")
}

val generateRevision by tasks.registering {
    description = "Writes BuildRevision.kt: the commit this build is made from"
    val out = layout.buildDirectory.file("generated/revision/dittocad/ui/BuildRevision.kt")
    val label = revisionLabel
    outputs.file(out)
    outputs.upToDateWhen { false }
    doLast {
        out.get().asFile.apply {
            parentFile.mkdirs()
            writeText(
                "package dittocad.ui\n\n" +
                    "/** The commit this build is made from and its time, written by the build; empty where it could not be read. */\n" +
                    "const val BUILD_REVISION = \"${label.get()}\"\n",
            )
        }
    }
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
    jvm()

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        d8()
    }

    sourceSets {
        commonMain { kotlin.srcDir(generateRevision.map { layout.buildDirectory.dir("generated/revision") }) }
        commonMain.dependencies {
            api(project(":dittocad-model"))
            api(project(":dittocad-drawing"))
            api(project(":dittocad-code-kotlin"))
            api(project(":dittocad-viewport"))
            api(project(":dittocad-constraints"))
            api(libs.compose.foundation)
            api(libs.compose.material3)
            api(libs.compose.lib)
            // The editor module host with its standard look, which the app runs on.
            api(libs.editor.module.frame)
            implementation(libs.compose.icons)
            implementation(libs.kotlinx.serialization.json)
        }
        jvmMain.dependencies {
            // The file picker's places on Windows: its known folders and how each drive is attached.
            implementation(libs.jna.platform)
            // The host's LWJGL libraries at kool's LWJGL version.
            implementation(project.dependencies.platform(libs.lwjgl.bom))
        }
        // Tests check solids where they stand and meshes where they are drawn ([InPart], [MeshPlacing]).
        jvmTest.languageSettings {
            optIn("dittocad.viewport.InPart")
            optIn("dittocad.viewport.MeshPlacing")
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            // The GPU's drawing of the model, as the desktop app gives the viewport.
            implementation(project(":dittocad-render"))
            implementation(libs.compose.ui.test)
            implementation(libs.kotlinx.coroutines.swing)
            runtimeOnly(libs.skiko.windows)
            runtimeOnly(libs.skiko.linux)
            runtimeOnly(libs.skiko.macos.x64)
            runtimeOnly(libs.skiko.macos.arm64)
        }
    }
}

// Tests never open a window or touch the machine's keyboard and mouse.
// The interface's tests are the build's slowest on the JVM (about 450 s of test time): four forks rather than two.
tasks.named<Test>("jvmTest") {
    systemProperty("java.awt.headless", "true")
    // kool, which draws the model on the GPU in some tests, extracts its native libraries here rather than the machine's temp folder.
    systemProperty("org.lwjgl.system.SharedLibraryExtractPath", layout.buildDirectory.dir("native").get().asFile.path)
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    // wgpu's native library as the root build makes it, put once for every test JVM (wgpuLibrary) and ahead of
    // wgpu4k's own copy on the classpath (wgpuLibraryJar).
    dependsOn(rootProject.tasks.named("wgpuLibrary"))
    systemProperty("java.library.path", rootProject.layout.buildDirectory.dir("native/wgpu").get().asFile.path)
    classpath = rootProject.files(rootProject.tasks.named("wgpuLibraryJar")) + classpath
    maxParallelForks = 4
    // AssemblyFileCostTest counts what editing a real assembly costs, only when given one: -PassemblyFile=<step, f3d or dittocad>.
    providers.gradleProperty("assemblyFile").orNull?.let { file ->
        systemProperty("dittocad.assemblyFile", file)
        outputs.upToDateWhen { false }
        // A real assembly needs the room the app has: a test's own 512 MB ran out on the owner's RC buggy, its 642 parts
        // open, and took the test process down after its report was written (2026-11-19).
        maxHeapSize = "6g"
    }
    // PartClickWhileOpeningTest picks the part of the given file named -PclickPart=<name> as it opens.
    providers.gradleProperty("clickPart").orNull?.let { systemProperty("dittocad.clickPart", it) }
    // SelectionOffersTest reads the standards' table of what each selection offers: an edit to it runs the tests again.
    inputs.file(rootProject.file("docs/ux-standards.md")).withPathSensitivity(PathSensitivity.RELATIVE)
}

// A test given a real assembly runs in a JVM of its own (jvmTestAlone): run again for the same file it is never taken as
// done already, which handed back the last run's report as this one's (PERF-36).
providers.gradleProperty("assemblyFile").orNull?.let {
    tasks.matching { it.name == "jvmTestAlone" }.configureEach { outputs.upToDateWhen { false } }
}
