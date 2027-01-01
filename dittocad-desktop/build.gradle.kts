import dittocad.packing.CrateLicences
import dittocad.packing.gitHubSignIn
import dittocad.packing.licences
import edu.sc.seis.launch4j.tasks.DefaultLaunch4jTask
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.codehaus.groovy.runtime.InvokerHelper
import java.nio.ByteBuffer
import java.nio.ByteOrder

buildscript {
    repositories { mavenCentral() }
    // For MergeJars (below), as cardSTUDIO builds its exe: it copies the libraries' compressed entries as they are.
    dependencies { classpath("org.apache.commons:commons-compress:1.27.1") }
}

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.launch4j)
    application
}

val appMain = "dittocad.desktop.MainKt"

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
}

dependencies {
    // The interface, the same on every platform; this module is its window, its exe and its startup on the desktop.
    implementation(project(":dittocad-ui"))
    implementation(project(":dittocad-revision"))
    implementation(project(":dittocad-art"))
    implementation("dittoTRACE:dittotrace-app")
    implementation("dittoTRACE-kernel:dittotrace-board")
    implementation("dittoTRACE-kernel:dittotrace-board-fabrication")
    implementation("dittoTRACE-kernel:dittotrace-board-view")
    implementation("dittoTRACE-kernel:dittotrace-export")
    implementation("dittoTRACE-kernel:dittotrace-expressions")
    implementation("dittoTRACE-kernel:dittotrace-project")
    implementation("dittoTRACE-kernel:dittotrace-step")
    // The model drawn by the GPU, through kool on WebGPU.
    implementation(project(":dittocad-render"))
    // kool's shared pictures, handed to the host's interface as its own ([SharedDrawing]).
    implementation("de.fabmax.kool:kool-core:0.20.0-SNAPSHOT")
    implementation("com.isycat:toolkit-pictures:${libs.versions.editor.module.host.get()}")
    implementation(libs.kotlinx.coroutines.swing)
    // The registry, to tell whether this dittoCAD opens its files on a double click; compose-lib writes it with the same.
    implementation(libs.jna.platform)
    // Six-axis controllers (3D mice) over HID: hidapi, its natives for every desktop platform inside.
    implementation(libs.hid4java)
    runtimeOnly(libs.skiko.windows)
    runtimeOnly(libs.skiko.linux)
    runtimeOnly(libs.skiko.macos.x64)
    runtimeOnly(libs.skiko.macos.arm64)
    // Native OS thumbnailer helpers (Windows COM IThumbnailProvider DLL, Linux thumbnailer ELF, macOS Quick Look extension).
    runtimeOnly("com.isycat:toolkit-single-native:${libs.versions.editor.module.host.get()}")
    testImplementation(kotlin("test"))
    testImplementation(libs.compose.ui.test)
    // OwnFolders, which gives each test JVM its own temporary folder as the launcher starts.
    testImplementation("org.junit.platform:junit-platform-launcher")
}

// Skia's layer asks for a garbage collection whenever the window has drawn nothing for a while, to free what it holds
// outside the heap. Asked for the usual way that stops every thread for a whole collection: 90 ms measured on the
// sample model, more on a larger heap, felt as a hitch the moment the pointer moves again. Collected alongside the app
// instead, nothing stops.
// The heap is held near what the app keeps, and given back once it rests. Left to itself the collector grew the heap
// toward its quarter of the machine and kept it: the RC buggy's collision search keeps 3 GB live at most but made the heap
// 12.4 GB, kept after; so (2026-11-26, PC, 16 GB allowed) it reaches 7.1 to 7.5 GB, down to 3.4 to 3.7 GB after 20 s at
// rest, the search no slower. The collector may take a fifth of the time rather than an eighth before it grows the
// heap; once the heap is more than 30% free after a collection it is made smaller; idle, one is made every 5 s.
val appJvmOptions = listOf(
    "--enable-native-access=ALL-UNNAMED",
    "-XX:+ExplicitGCInvokesConcurrent",
    "-XX:GCTimeRatio=4",
    "-XX:MaxHeapFreeRatio=30",
    "-XX:MinHeapFreeRatio=10",
    "-XX:G1PeriodicGCInterval=5000",
    // No hsperfdata file in the system's temporary folder for each run: nothing reads it.
    "-XX:-UsePerfData",
)

application {
    mainClass.set(appMain)
    applicationDefaultJvmArgs = appJvmOptions
}

// The icons scaled from the app's artwork: the exe's, the window's, the opening card's and the documents'.
val appIcons = project(":dittocad-art").tasks.named("appIcons")
val iconFolder = layout.dir(appIcons.map { it.outputs.files.singleFile })

// The modules of the Java runtime the exe ships (bundledRuntime, below, says why each is there), and those they bring.
val runtimeModules = listOf(
    "java.base",
    "java.desktop",
    "java.logging",
    "java.management",
    "java.net.http",
    "jdk.management",
    "jdk.httpserver",
    "jdk.unsupported",
)
val runtimeModulesBrought = listOf("java.datatransfer", "java.prefs", "java.xml")

// The JDK the build compiles with: the exe's runtime is made from it, unless -PruntimeJdk names another.
val jdk = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(libs.versions.jdk.get().toInt())) }
val runtimeJdk: Provider<Directory> = providers.gradleProperty("runtimeJdk").map { layout.projectDirectory.dir(it) }
    .orElse(jdk.map { it.metadata.installationPath })

// Read the notices from the same checkout as the editor and its kernel.
val trace = rootProject.layout.projectDirectory.dir("dittoTRACE")
val traceNotices = providers.fileContents(trace.file("third-party/third-party.txt")).asText.map { text ->
    val rows = text.lineSequence().filter { it.startsWith("part |") || it.startsWith("module |") }
        .map { it.split('|').map(String::trim) }.toList()
    fun notice(what: String, covers: String, name: String? = null): String {
        val row = rows.single { it[1] == what && (name == null || it[2] == name) }
        val files = row[6].split(' ').joinToString(" ") {
            if (it == "LICENSE" || it.startsWith("kernel/")) it else "third-party/licenses/$it"
        }
        return "$covers | ${row[2]}: ${row[3]} | ${row[4]} | ${row[5]} | $files"
    }
    val renderer = "com.isycat:ditto3d-renderer*"
    listOf(
        notice("this repository", "dittoTRACE:dittotrace-app dittoTRACE:dittotrace-painting"),
        notice("kernel/", "dittoTRACE:kernel:dittotrace-* kernel:dittotrace-* dittoTRACE-kernel:dittotrace-*"),
        notice("dittotrace-desktop/icons/, TraceMark.kt", "file:trace-mark"),
        notice(renderer, renderer),
        notice("wgpu-native", "file:trace-rust", "Rust"),
        notice("wgpu-native", "file:trace-packages", "Rust packages"),
    )
}
val packedModules = runtimeModules + runtimeModulesBrought
val packedLicences = licences(configurations.runtimeClasspath.get()) {
    also.add("file:jetbrains-mono")
    also.addAll("file:trace-mark", "file:trace-rust", "file:trace-packages")
    includedLines.addAll(traceNotices)
    includedTexts.from(
        trace.asFileTree.matching {
            include("LICENSE", "kernel/REUSE.toml", "kernel/LICENSES/*.txt", "third-party/licenses/**")
        },
    )
    runtimeLegal.from(runtimeJdk.map { it.dir("legal") })
    modules.set(packedModules)
    written.from(rootProject.tasks.named<CrateLicences>("wgpuLicences").flatMap { it.output })
}

// The app's borderless mark (opening card, title bar), rounded-tile window icon (taskbar, Alt-Tab),
// and light folded-page document icons (Windows DefaultIcon and Linux hicolor MIME icons).
tasks.processResources {
    from(appIcons) {
        include("app-icon.png", "window-icon.png", "dittoCAD-doc.ico", "dittoCAD-doc.png")
        into("dittocad")
    }
    // What the app is packed with that others made, for its About dialog.
    from(packedLicences) { into("dittocad") }
    // Where GitHub is signed in to, as the build is told; empty, the app offers no GitHub.
    from(resources.text.fromString(gitHubSignIn().get()).asFile()) {
        rename { "github-sign-in.txt" }
        into("dittocad")
    }
}

tasks.test {
    val sample = trace.dir("dittotrace-app/samples/blinking-light")
    inputs.dir(sample)
    systemProperty("dittocad.traceSample", sample.asFile.absolutePath)
    // Off-screen rendering only: the tests draw into images and never open a window.
    systemProperty("java.awt.headless", "true")
    // The off-screen UI check's edits (OwnModelEditsTest) hold the sample model and every edit's own documents at once.
    maxHeapSize = "3g"
    // The sample model the tests open, the edits OwnModelEditsTest makes and the launcher PortableLauncherTest reads.
    listOf("samples/sample-model.dittocad", "tools/deploy/own-model-edits.txt", "tools/deploy/Portable.cs").forEach {
        inputs.file(rootProject.file(it)).withPathSensitivity(PathSensitivity.RELATIVE)
    }
}

// Every JVM the build starts with the app's classes finds wgpu's library where the root build puts it: started without,
// wgpu4k extracts its own copy into the first folder of java.library.path, the JDK's own bin, which every later JVM on
// that JDK then loads in place of the build's.
listOf(tasks.withType<Test>(), tasks.withType<JavaExec>()).forEach { started ->
    started.configureEach {
        dependsOn(rootProject.tasks.named("wgpuLibrary"))
        val wgpu = rootProject.layout.buildDirectory.dir("native/wgpu").get().asFile.path
        (this as JavaForkOptions).systemProperty("java.library.path", wgpu)
    }
}

/** Renders the window's content off-screen to images, without opening a window: `gradlew :dittocad-desktop:snapshot`. */
val snapshot by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Renders the app's window content and its opening card off-screen to build/snapshots."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set(appMain)
    val folder = layout.buildDirectory.dir("snapshots").get().asFile
    args(
        "--snapshot",
        folder.resolve("app.png").path,
        "--select-hole",
        "--card",
        folder.resolve("card.png").path,
        "--drawing",
        folder.resolve("drawing.png").path,
        rootProject.layout.projectDirectory.file("samples/sample-model.dittocad").asFile.path,
    )
    systemProperty("java.awt.headless", "true")
    outputs.dir(folder)
    outputs.upToDateWhen { false }
}

/**
 * Merges jars into one without unpacking them: each entry's compressed bytes are copied as they are, and where two jars
 * have the same path the first one's wins. cardSTUDIO's task, with commons-compress's current way of opening a zip.
 */
abstract class MergeJars : DefaultTask() {
    /** The jars, in classpath order: the app's own first. */
    @get:Classpath
    abstract val jars: ConfigurableFileCollection

    @get:Input
    abstract val mainClass: Property<String>

    /** The commit the jar is built from, kept in its manifest as Git-Commit so an installed exe says what it is. */
    @get:Input
    abstract val commit: Property<String>

    @get:OutputFile
    abstract val archiveFile: RegularFileProperty

    @TaskAction
    fun merge() {
        val seen = HashSet<String>()
        ZipArchiveOutputStream(archiveFile.get().asFile).use { out ->
            val manifest = ZipArchiveEntry("META-INF/MANIFEST.MF")
            out.putArchiveEntry(manifest)
            out.write("Manifest-Version: 1.0\r\nMain-Class: ${mainClass.get()}\r\nGit-Commit: ${commit.get()}\r\n\r\n".toByteArray())
            out.closeArchiveEntry()
            seen += manifest.name
            for (jar in jars.files.filter { it.isFile }) {
                ZipFile.builder().setFile(jar).get().use { zip ->
                    for (entry in zip.entriesInPhysicalOrder) {
                        if (seen.add(entry.name)) out.addRawArchiveEntry(entry, zip.getRawInputStream(entry))
                    }
                }
            }
        }
    }
}

/** The version the packed app carries: `-PreleaseVersion=<x.y.z>`, as the release workflow gives it, else the next release's. */
val appVersion: String =
    providers.gradleProperty("releaseVersion").filter { it.isNotEmpty() }.orElse(providers.gradleProperty("dittocad.version")).get()

/** A name for this build alone: the time it ran, written short. */
abstract class BuildStamp : ValueSource<String, ValueSourceParameters.None> {
    override fun obtain(): String = System.currentTimeMillis().toString(Character.MAX_RADIX)
}

// One stamp for the whole build, so the jar and the folder it goes in agree.
val buildStamp = providers.of(BuildStamp::class) {}

// wgpu4k's native memory, aligned for the pointers written into it: from JDK 28 the JVM refuses an unaligned pointer and
// the GPU never starts (ffi-align/FfiAlign.java). Its classes go first in the exe's jar, ahead of wgpu4k's own.
val ffiAligned by tasks.registering(Exec::class) {
    description = "Makes wgpu4k's memory allocator align what it allocates for pointers"
    val native = configurations.runtimeClasspath.map { jars -> jars.single { it.name.startsWith("wgpu4k-native-jvm-") } }
    val patcher = layout.projectDirectory.file("ffi-align/FfiAlign.java")
    val out = layout.buildDirectory.file("ffi-align/ffi-aligned.jar")
    inputs.file(native)
    inputs.file(patcher)
    outputs.file(out)
    executable = jdk.get().executablePath.asFile.path
    argumentProviders += CommandLineArgumentProvider { listOf(patcher.asFile.path, native.get().path, out.get().asFile.path) }
}

fun platformOf(osName: String) = osName.lowercase().let { os ->
    when {
        "windows" in os -> "windows"
        "mac" in os || "darwin" in os -> "mac"
        else -> "linux"
    }
}

// The platform the app is packed for, as Skia names its libraries: this machine's, or -PtargetOs's on x86-64 (the root
// build's targetOs).
val skiaPlatform = run {
    val here = platformOf(System.getProperty("os.name"))
    val os = providers.gradleProperty("targetOs").getOrElse(here)
    val arch = if (os == here && System.getProperty("os.arch") == "aarch64") "arm64" else "x64"
    "${if (os == "mac") "macos" else os}-$arch"
}

// The jar the packed app runs: the app and every runtime library, Skia in the target platform's build only.
val fatJar by tasks.registering(MergeJars::class) {
    description = "Merges the app and its runtime libraries into the jar the packed app runs"
    val skia = "skiko-awt-runtime-$skiaPlatform"
    val oneSkia = configurations.runtimeClasspath.map { jars ->
        jars.filter { "skiko-awt-runtime-" !in it.name || skia in it.name }
    }
    // wgpu's native library as the root build makes it goes ahead of the copy in wgpu4k's jar.
    jars.from(rootProject.tasks.named("wgpuLibraryJar"), ffiAligned, tasks.jar, oneSkia)
    mainClass.set(appMain)
    commit.set(providers.exec { commandLine("git", "rev-parse", "HEAD") }.standardOutput.asText.map { it.trim() })
    // Named for what went into it, so each build's jar is a file of its own: an app already running keeps reading the
    // jar it started from while the next build writes another (regression case 93).
    archiveFile.set(layout.buildDirectory.file(buildStamp.map { "libs/dittoCAD-$it.jar" }))
    // Only this build's jar is kept here: the exe runs its own copy.
    val libs = layout.buildDirectory.dir("libs")
    doFirst {
        libs.get().asFile.listFiles { file -> file.name.startsWith("dittoCAD-") || file.name == "app-all.jar" }?.forEach { it.delete() }
    }
}

// The Java the exe runs on, made with jlink from the build's own JDK and shipped beside it, so nothing is installed. Its
// modules are those jdeps finds the app's jar using (java.base, java.desktop, java.logging, java.management for the freeze
// watch, which ran without it and wrote no freeze, jdk.management for the heap's rest, which set the heap's free room
// through HotSpot's own bean and failed for want of it, java.net.http for the updater's look at the releases, without
// which a release ended as it started, jdk.httpserver for the MCP server) and jdk.unsupported, which
// the native libraries (Skia, LWJGL, kool) reach by reflection; user scripts run in kotl, on java.base alone. Its folder
// is named for the JDK's version and how it is made: it is made again only when either changes, never under a running
// app. It holds the archive of the JDK's own classes that the app's archive (below) is made on. `-PruntimeJdk=<folder>`
// makes it from that JDK instead, as one newer than the build's whose AOT cache keeps compiled code (JDK 28 on).
val runtimeVersion = runtimeJdk.map { home ->
    home.file("release").asFile.readLines().first { it.startsWith("JAVA_RUNTIME_VERSION=") }.substringAfter('=').trim('"')
}

// A runtime JDK for another platform (-PruntimeJdk=<a Windows JDK> on Linux, as tools/deploy/cloud-exe.sh builds the
// Windows exe) is linked by the build's own jlink from its jmods; the two must be the same release, which jlink checks.
// Its class archive is written by the exe as it unpacks (Portable.cs), since only a JVM of its platform can write it.
val runtimeOs = runtimeJdk.map { home ->
    platformOf(home.file("release").asFile.readLines().first { it.startsWith("OS_NAME=") }.substringAfter('='))
}
val runtimeForHere = runtimeOs.map { it == platformOf(System.getProperty("os.name")) }
// Named for its modules and platform too, so a runtime made otherwise is made beside it, never over one a running app is
// using.
val runtimeFolder = runtimeVersion.zip(runtimeOs) { version, os -> "runtime/$version-$os-cds-management-hotspot-http" }
val bundledRuntime by tasks.registering(Exec::class) {
    description = "Makes the Java runtime the exe ships with, from the build's JDK or -PruntimeJdk"
    val modules = runtimeModules.joinToString(",")
    val target = layout.buildDirectory.dir(runtimeFolder.map { "launch4j/$it" })
    inputs.property("modules", modules)
    inputs.property("jdk", runtimeVersion)
    outputs.dir(target)
    val here = runtimeForHere.get()
    val jmods = runtimeJdk.map { it.dir("jmods").asFile.path }
    executable = (if (here) runtimeJdk.get() else jdk.get().metadata.installationPath).file("bin/jlink").asFile.path
    argumentProviders += CommandLineArgumentProvider {
        listOf(
            "--add-modules", modules, "--strip-debug", "--no-man-pages", "--no-header-files", "--compress", "zip-9",
            "--output", target.get().asFile.path,
        ) + if (here) listOf("--generate-cds-archive") else listOf("--module-path", jmods.get())
    }
    // jlink writes only into a folder that does not exist yet.
    doFirst { target.get().asFile.deleteRecursively() }
    // wgpu's native library goes in its bin, where the runtime's java.library.path finds it: nothing is extracted at start.
    val wgpu = rootProject.layout.buildDirectory.dir("native/wgpu")
    dependsOn(rootProject.tasks.named("wgpuLibrary"))
    inputs.dir(wgpu)
    // The licences in About are of the modules linked, no more and no fewer.
    val listed = packedModules.toSet()
    doLast {
        val linked = target.get().asFile.resolve("legal").list().orEmpty().toSet()
        check(linked == listed) { "The runtime holds the modules $linked, and About's licences are of $listed" }
    }
    doLast { wgpu.get().asFile.listFiles()?.forEach { it.copyTo(target.get().asFile.resolve("bin/${it.name}"), overwrite = true) } }
}

// `gradlew :dittocad-desktop:runtimeCheck`: a user's script runs on the shipped runtime, and the app's jar holds the whole
// Kotlin standard library (BundledRuntimeCheck).
val runtimeCheck by tasks.registering(Exec::class) {
    description = "Runs a Kotlin script on the runtime the exe ships with and checks the app's jar's standard library"
    group = "verification"
    dependsOn(bundledRuntime, fatJar, tasks.named("testClasses"))
    val runtime = layout.buildDirectory.dir(runtimeFolder.map { "launch4j/$it" })
    val app = fatJar.flatMap { it.archiveFile }
    val checks = sourceSets.test.map { it.output.classesDirs }
    val stdlib = configurations.runtimeClasspath.map { jars -> jars.single { Regex("kotlin-stdlib-[0-9.]+[.]jar").matches(it.name) } }
    inputs.files(app, checks)
    // Set once the runtime is made: it may not exist when the build is configured.
    doFirst {
        val bin = runtime.get().dir("bin").asFile
        (this as Exec).executable = listOf("java.exe", "java").map(bin::resolve).first { it.isFile }.path
    }
    argumentProviders += CommandLineArgumentProvider {
        val classpath = (listOf(app.get().asFile) + checks.get().files).joinToString(File.pathSeparator)
        listOf("-cp", classpath, "dittocad.desktop.BundledRuntimeCheckKt", app.get().asFile.path, stdlib.get().path)
    }
}
tasks.named("check") { dependsOn(runtimeCheck) }

// `gradlew :dittocad-desktop:appImage [-PruntimeJdk=<jdk>]`: the app as jpackage lays it out, in build/app-image/dittoCAD:
// dittoCAD.exe, the runtime and, in app, the merged jar. Its launcher starts any runtime, an early-access one too, which
// Launch4j's crashes on. No AOT cache is named: training one meant running the app only to record what it loaded, a
// synthetic load the build never makes.
val appImage by tasks.registering(Exec::class) {
    description = "Lays the app out with jpackage's launcher, its runtime and its jar"
    dependsOn(bundledRuntime, appIcons)
    val app = fatJar.flatMap { it.archiveFile }
    val runtime = layout.buildDirectory.dir(runtimeFolder.map { "launch4j/$it" })
    val staging = layout.buildDirectory.dir("app-input")
    val target = layout.buildDirectory.dir("app-image")
    val icon = iconFolder.map {
        when (platformOf(System.getProperty("os.name"))) {
            "mac" -> it.file("dittoCAD.icns")
            "windows" -> it.file("dittoCAD.ico")
            else -> it.file("window-icon.png")
        }
    }
    val docIcns = iconFolder.map { it.file("dittoCAD-doc.icns") }
    // Plain values, so the configuration cache keeps no reference to this script.
    val name = rootProject.name
    val main = appMain
    // Off Windows the runtime's bin is not searched for libraries: wgpu's goes beside the jar, and is looked for there.
    val windows = platformOf(System.getProperty("os.name")) == "windows"
    val besideJar = if (windows) emptyList() else listOf("-Djava.library.path=\$APPDIR")
    val options = (appJvmOptions + besideJar).flatMap { listOf("--java-options", it) }
    val version = appVersion
    // jpackage refuses a Mac version that starts with 0: there the bundle's Info.plist is given it instead.
    val named = if (platformOf(System.getProperty("os.name")) == "mac") emptyList() else listOf("--app-version", version)
    val wgpu = rootProject.layout.buildDirectory.dir("native/wgpu")
    dependsOn(rootProject.tasks.named("wgpuLibrary"))
    inputs.dir(wgpu)
    inputs.property("version", version)
    inputs.file(app)
    inputs.dir(runtime)
    outputs.dir(target)
    executable = runtimeJdk.get().file("bin/jpackage").asFile.path
    // jpackage takes a folder of the jars to ship and writes only where nothing is yet.
    doFirst {
        staging.get().asFile.run {
            deleteRecursively()
            mkdirs()
            app.get().asFile.copyTo(resolve(app.get().asFile.name))
            if (!windows) wgpu.get().asFile.listFiles()?.forEach { it.copyTo(resolve(it.name)) }
        }
        target.get().asFile.deleteRecursively()
    }
    argumentProviders += CommandLineArgumentProvider {
        listOf(
            "--type", "app-image", "--name", name, "--dest", target.get().asFile.path,
            "--input", staging.get().asFile.path, "--main-jar", app.get().asFile.name, "--main-class", main,
            "--runtime-image", runtime.get().asFile.path, "--icon", icon.get().asFile.path,
        ) + named + options
    }
    doLast {
        val mac = System.getProperty("os.name").startsWith("Mac")
        if (!mac) return@doLast
        val bundle = target.get().dir("$name.app").asFile
        if (!bundle.isDirectory) return@doLast
        val icnsFile = docIcns.get().asFile
        if (icnsFile.isFile) {
            icnsFile.copyTo(bundle.resolve("Contents/Resources/${icnsFile.name}"), overwrite = true)
        }
        val plist = bundle.resolve("Contents/Info.plist")
        if (plist.isFile) {
            val docTypesXml = """
                <key>CFBundleDocumentTypes</key>
                <array>
                    <dict>
                        <key>CFBundleTypeName</key><string>dittoCAD document</string>
                        <key>CFBundleTypeRole</key><string>Editor</string>
                        <key>LSHandlerRank</key><string>Owner</string>
                        <key>CFBundleTypeIconFile</key><string>dittoCAD-doc</string>
                        <key>LSItemContentTypes</key><array><string>com.isycat.dittocad.document</string></array>
                        <key>CFBundleTypeExtensions</key><array><string>dittocad</string></array>
                    </dict>
                    <dict>
                        <key>CFBundleTypeName</key><string>STEP file</string>
                        <key>CFBundleTypeRole</key><string>Editor</string>
                        <key>LSHandlerRank</key><string>Alternate</string>
                        <key>CFBundleTypeIconFile</key><string>dittoCAD-doc</string>
                        <key>LSItemContentTypes</key><array><string>public.step</string></array>
                        <key>CFBundleTypeExtensions</key><array><string>step</string><string>stp</string></array>
                    </dict>
                    <dict>
                        <key>CFBundleTypeName</key><string>STEP file with a dittoCAD document</string>
                        <key>CFBundleTypeRole</key><string>Editor</string>
                        <key>LSHandlerRank</key><string>Owner</string>
                        <key>CFBundleTypeIconFile</key><string>dittoCAD-doc</string>
                        <key>LSItemContentTypes</key><array><string>com.isycat.dittocad.stepx</string></array>
                        <key>CFBundleTypeExtensions</key><array><string>stepx</string></array>
                    </dict>
                </array>
                <key>UTExportedTypeDeclarations</key>
                <array>
                    <dict>
                        <key>UTTypeIdentifier</key><string>com.isycat.dittocad.document</string>
                        <key>UTTypeDescription</key><string>dittoCAD document</string>
                        <key>UTTypeIconFile</key><string>dittoCAD-doc</string>
                        <key>UTTypeConformsTo</key><array><string>public.data</string><string>public.text</string></array>
                        <key>UTTypeTagSpecification</key>
                        <dict>
                            <key>public.filename-extension</key><array><string>dittocad</string></array>
                            <key>public.mime-type</key><string>application/x-dittocad</string>
                        </dict>
                    </dict>
                    <dict>
                        <key>UTTypeIdentifier</key><string>com.isycat.dittocad.stepx</string>
                        <key>UTTypeDescription</key><string>STEP file with a dittoCAD document</string>
                        <key>UTTypeIconFile</key><string>dittoCAD-doc</string>
                        <key>UTTypeConformsTo</key><array><string>public.data</string></array>
                        <key>UTTypeTagSpecification</key>
                        <dict>
                            <key>public.filename-extension</key><array><string>stepx</string></array>
                            <key>public.mime-type</key><string>application/x-dittocad-stepx</string>
                        </dict>
                    </dict>
                </array>
            """.trimIndent()
            val text = plist.readText()
            if ("CFBundleDocumentTypes" !in text) {
                plist.writeText(text.replace("</dict>\n</plist>", "$docTypesXml\n</dict>\n</plist>"))
            }
            val versions = Regex("(<key>CFBundle(?:ShortVersionString|Version)</key>\\s*<string>)[^<]*")
            plist.writeText(plist.readText().replace(versions) { it.groupValues[1] + version })
        }
        val macThumbSource = ZipFile.builder().setFile(app.get().asFile).get().use { z ->
            val e = z.getEntry("toolkit/single/native/macos/thumbnailer_mac.m") ?: return@use null
            val out = temporaryDir.apply { mkdirs() }.resolve("thumbnailer_mac.m")
            z.getInputStream(e).use { input -> out.outputStream().use { input.copyTo(it) } }
            out
        }
        if (macThumbSource != null) {
            val appex = bundle.resolve("Contents/PlugIns/dittoCADThumbnailer.appex")
            val bin = appex.resolve("Contents/MacOS").apply { mkdirs() }.resolve("dittoCADThumbnailer")
            val compile = ProcessBuilder(
                "xcrun", "clang", "-fobjc-arc", "-O2", "-e", "_NSExtensionMain",
                "-framework", "Foundation", "-framework", "QuickLookThumbnailing",
                "-framework", "ImageIO", "-framework", "CoreGraphics",
                macThumbSource.absolutePath, "-o", bin.absolutePath,
            ).redirectErrorStream(true).start()
            val log = compile.inputStream.bufferedReader().readText()
            check(compile.waitFor() == 0) { "dittoCAD macOS thumbnailer compile failed:\n$log" }
            appex.resolve("Contents/Info.plist").writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
                <plist version="1.0">
                <dict>
                    <key>CFBundleDevelopmentRegion</key><string>en</string>
                    <key>CFBundleDisplayName</key><string>dittoCAD Thumbnails</string>
                    <key>CFBundleExecutable</key><string>dittoCADThumbnailer</string>
                    <key>CFBundleIdentifier</key><string>com.isycat.dittocad.thumbnailer</string>
                    <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
                    <key>CFBundleName</key><string>dittoCADThumbnailer</string>
                    <key>CFBundlePackageType</key><string>XPC!</string>
                    <key>CFBundleShortVersionString</key><string>1.0</string>
                    <key>CFBundleVersion</key><string>1</string>
                    <key>NSExtension</key>
                    <dict>
                        <key>NSExtensionAttributes</key>
                        <dict>
                            <key>QLSupportedContentTypes</key>
                            <array>
                                <string>com.isycat.dittocad.document</string>
                                <string>public.step</string>
                                <string>com.isycat.dittocad.stepx</string>
                            </array>
                            <key>QLThumbnailMinimumDimension</key><integer>0</integer>
                        </dict>
                        <key>NSExtensionPointIdentifier</key><string>com.apple.quicklook.thumbnail</string>
                        <key>NSExtensionPrincipalClass</key><string>DittoThumbnailProvider</string>
                    </dict>
                </dict>
                </plist>
                """.trimIndent() + "\n",
            )
        }
        val sign = ProcessBuilder("codesign", "--force", "--deep", "--sign", "-", bundle.absolutePath)
            .redirectErrorStream(true).start()
        val signLog = sign.inputStream.bufferedReader().readText()
        check(sign.waitFor() == 0) { "codesign failed:\n$signLog" }
    }
}

/**
 * The portable exe as tools/deploy/pack-portable.ps1 lays it out: Portable.cs compiled into a Windows stub, then the app
 * as a zip (its runtime, its jar in app, and dittoCAD.launch naming the JVM's options and main class), then a trailer:
 * the build's id in 64 bytes, the zip's length, the magic. Built on any platform: the stub is compiled by .NET
 * Framework's csc on Windows and Mono's mcs elsewhere (Ubuntu's mono-mcs and mono-devel).
 */
abstract class PackPortable : DefaultTask() {
    @get:InputFile
    abstract val stubSource: RegularFileProperty

    @get:InputFile
    abstract val icon: RegularFileProperty

    @get:InputFile
    abstract val jar: RegularFileProperty

    @get:InputDirectory
    abstract val runtime: DirectoryProperty

    @get:Input
    abstract val jvmOptions: ListProperty<String>

    @get:Input
    abstract val mainClass: Property<String>

    /** The app's version, two or three numbers. */
    @get:Input
    abstract val version: Property<String>

    @get:Input
    abstract val commit: Property<String>

    @get:OutputFile
    abstract val exe: RegularFileProperty

    @get:javax.inject.Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun pack() {
        val out = exe.get().asFile
        val work = temporaryDir.apply { listFiles()?.forEach { it.deleteRecursively() } }
        val stub = work.resolve("stub.exe")
        // Windows' own version is four numbers.
        val fourNumbers = (version.get().split('.') + List(VERSION_PARTS) { "0" }).take(VERSION_PARTS).joinToString(".")
        val attributes = work.resolve("Version.cs").apply {
            writeText(
                listOf(
                    "AssemblyProduct(\"dittoCAD\")",
                    "AssemblyTitle(\"dittoCAD\")",
                    "AssemblyVersion(\"$fourNumbers\")",
                    "AssemblyFileVersion(\"$fourNumbers\")",
                    "AssemblyInformationalVersion(\"${version.get()}+${commit.get().take(COMMIT_SHOWN)}\")",
                ).joinToString("\n") { "[assembly: System.Reflection.$it]" },
            )
        }
        val windows = "windows" in System.getProperty("os.name").lowercase()
        val compiler = if (windows) {
            File(System.getenv("WINDIR"), "Microsoft.NET/Framework64/v4.0.30319/csc.exe").path
        } else {
            System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, "mcs") }.firstOrNull(File::isFile)?.path
                ?: throw GradleException("No C# compiler to make the exe's stub: install Mono's (apt-get install mono-mcs mono-devel)")
        }
        val references =
            listOf("System", "System.Core", "System.Windows.Forms", "System.IO.Compression", "System.IO.Compression.FileSystem")
        exec.exec {
            commandLine(
                listOf(
                    compiler,
                    "-nologo",
                    "-target:winexe",
                    "-platform:x64",
                    "-optimize",
                    "-out:${stub.path}",
                    "-win32icon:${icon.get().asFile.path}",
                ) +
                    (if (windows) emptyList() else listOf("-sdk:4.5")) +
                    references.map { "-r:$it.dll" } + listOf(stubSource.get().asFile.path, attributes.path),
            )
        }
        val app = jar.get().asFile
        val zip = work.resolve("app.zip")
        ZipArchiveOutputStream(zip).use { z ->
            fun add(name: String, file: File, stored: Boolean) {
                val entry = ZipArchiveEntry(file, name).apply { if (stored) method = ZipArchiveEntry.STORED }
                z.putArchiveEntry(entry)
                file.inputStream().use { it.copyTo(z) }
                z.closeArchiveEntry()
            }
            val runtimeDir = runtime.get().asFile
            runtimeDir.walkTopDown().filter(File::isFile).sortedBy { it.path }
                .forEach { add("runtime/" + it.relativeTo(runtimeDir).invariantSeparatorsPath, it, stored = false) }
            // A jar's entries are compressed already.
            add("app/${app.name}", app, stored = true)
            val launch = jvmOptions.get() + listOf("-cp", "\$HOME\\app\\${app.name}", "main=${mainClass.get()}")
            z.putArchiveEntry(ZipArchiveEntry("dittoCAD.launch"))
            z.write(launch.joinToString("\r\n", postfix = "\r\n").toByteArray())
            z.closeArchiveEntry()
        }
        val id = "${app.nameWithoutExtension}-jre".toByteArray().copyOf(ID_BYTES)
        out.parentFile.mkdirs()
        out.outputStream().buffered().use { o ->
            listOf(stub, zip).forEach { part -> part.inputStream().use { it.copyTo(o) } }
            o.write(id)
            o.write(ByteBuffer.allocate(Long.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN).putLong(zip.length()).array())
            o.write(MAGIC.toByteArray())
        }
        logger.lifecycle(
            "PACKED ${out.path} (${out.length() / (1 shl 20)} MB, build ${app.nameWithoutExtension}-jre, commit ${commit.get()})",
        )
    }

    companion object {
        // Portable.cs's trailer: the id's length and the magic.
        const val ID_BYTES = 64
        const val MAGIC = "DCADPK01"

        const val VERSION_PARTS = 4

        // The commit as Windows shows it in the exe's version, as pack-portable.ps1 writes it.
        const val COMMIT_SHOWN = 12
    }
}

// `gradlew :dittocad-desktop:portableExe [-PtargetOs=windows -PruntimeJdk=<Windows JDK>]`: the one-file Windows exe in
// build/portable/dittoCAD.exe, carrying the app and its Java runtime. From Linux this is how the cloud builds it
// (tools/deploy/cloud-exe.sh).
val portableExe by tasks.registering(PackPortable::class) {
    description = "Packs the app, its jar and its Java runtime into one portable Windows exe"
    stubSource.set(rootProject.layout.projectDirectory.file("tools/deploy/Portable.cs"))
    icon.set(layout.file(appIcons.map { it.outputs.files.singleFile.resolve("dittoCAD.ico") }))
    jar.set(fatJar.flatMap { it.archiveFile })
    runtime.set(layout.dir(bundledRuntime.map { it.outputs.files.singleFile }))
    jvmOptions.set(appJvmOptions)
    mainClass.set(appMain)
    version.set(appVersion)
    commit.set(fatJar.flatMap { it.commit })
    exe.set(layout.buildDirectory.file("portable/dittoCAD.exe"))
}

// `gradlew :dittocad-desktop:createExe`: Launch4j wraps the merged jar into build/launch4j/dittoCAD.exe, as for cardSTUDIO.
tasks.withType<DefaultLaunch4jTask> {
    dependsOn(fatJar, appIcons, bundledRuntime)
    setJarTask(fatJar.get())
    icon = iconFolder.get().file("dittoCAD.ico").asFile.absolutePath
    outfile = "${rootProject.name}.exe"
    mainClassName = appMain
    // The runtime beside the exe; no other Java is looked for, and an older one could not load the app's classes.
    // Launch4j's own launcher crashes on an early-access runtime (28-ea), with or without this least version.
    bundledJrePath = runtimeFolder
    jreMinVersion = libs.versions.jdk.get()
    // kool, Skia and wgpu call native code: allowed, rather than warned about at every start. No class-data archive is
    // named here: the deploy trains a JDK AOT cache (the classes loaded and linked, and method profiles) beside the jar
    // and names it in dittoCAD.l4j.ini once checked. The JVM refuses to start given both an AOT cache and a CDS archive.
    jvmOptions = appJvmOptions.toSet()
    productName = rootProject.name
    fileDescription = rootProject.name
    // The jar stays beside the exe, in lib, under its build's own name: the exe only starts it, and a running app never
    // reads from a file a later build writes. Launch4j types this as Object.
    dontWrapJar = true
    // A folder of its own for each build: Launch4j empties the folder it copies into, and must never touch a jar an
    // app is running from.
    libraryDir.set(buildStamp.map { "lib/$it" })
    InvokerHelper.invokeMethod(copyConfigurable, "set", files(fatJar))
    // Earlier builds' folders go once no running app holds their jar; one still in use stays until it is let go.
    val lib = layout.buildDirectory.dir("launch4j/lib")
    val current = buildStamp
    // So are runtimes for a JDK the build no longer uses.
    val runtimes = layout.buildDirectory.dir("launch4j/runtime")
    val runtime = runtimeFolder.map { it.substringAfter('/') }
    doLast {
        val keep = current.get()
        lib.get().asFile.listFiles { file -> file.name != keep }?.forEach { it.deleteRecursively() }
        runtimes.get().asFile.listFiles { file -> file.name != runtime.get() }?.forEach { it.deleteRecursively() }
    }
}

// The host's packaging tool, whose sign-release signs a release for the app's own updates (docs/updates.md of the host).
val releaseSigning: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}
dependencies { releaseSigning("com.isycat:toolkit-package:${libs.versions.editor.module.host.get()}") }

// `gradlew :dittocad-desktop:signRelease -PreleaseVersion=<x.y.z> -Prelease.dir=<folder>`, the key in RELEASE_KEY alone:
// the folder has a folder for each system (windows-x64, linux-x64, macos-arm64) with the one file of it that updates, and
// gets the release's manifest, update.json, beside them. The key goes to the tool on its input, never in a file or argument.
val signRelease by tasks.registering(JavaExec::class) {
    description = "Signs a release's files for the app's own updates"
    group = "distribution"
    classpath = releaseSigning
    mainClass.set("toolkit.packaging.Cli")
    outputs.upToDateWhen { false }
    val folder = providers.gradleProperty("release.dir").map(::File)
    val version = providers.gradleProperty("releaseVersion")
    // The keys the app was built to know, where a check names its own; isycat's otherwise, which the tool knows itself.
    val keys = providers.gradleProperty("release.publicKeys").map { it.split(',') }.orElse(emptyList())
    argumentProviders.add(
        CommandLineArgumentProvider {
            val directory = folder.get()
            val files = directory.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }.map { system ->
                val file = system.listFiles().orEmpty().singleOrNull()
                    ?: throw GradleException("$system has more or less than one file")
                "${system.name}=${file.absolutePath}"
            }
            listOf("sign-release", directory.resolve("update.json").absolutePath, "--program", "dittocad", "--version", version.get()) +
                keys.get().flatMap { listOf("--public", it) } + files
        },
    )
    doFirst {
        val secret = System.getenv("RELEASE_KEY")?.takeIf { it.isNotBlank() }
            ?: throw GradleException("the environment has no RELEASE_KEY to sign the release with")
        (this as JavaExec).standardInput = secret.byteInputStream()
    }
}
