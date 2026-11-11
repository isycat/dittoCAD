import edu.sc.seis.launch4j.tasks.DefaultLaunch4jTask
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.codehaus.groovy.runtime.InvokerHelper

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
    jvmToolchain(21)
}

dependencies {
    // The interface, the same on every platform; this module is its window, its exe and its startup on the desktop.
    implementation(project(":dittocad-ui"))
    implementation(libs.kotlinx.coroutines.swing)
    // The registry, to tell whether this dittoCAD opens its files on a double click; compose-lib writes it with the same.
    implementation(libs.jna.platform)
    runtimeOnly(libs.skiko.windows)
    runtimeOnly(libs.skiko.linux)
    runtimeOnly(libs.skiko.macos.x64)
    runtimeOnly(libs.skiko.macos.arm64)
    testImplementation(kotlin("test"))
    testImplementation(libs.compose.ui.test)
}

application {
    mainClass.set(appMain)
}

// ella's art (branding/icon_2.png) scaled by the app's own code (AppIcon.kt) into the exe's icon and the app's icon. It runs
// on the compiled classes and the libraries, not the app's resources, which take its output.
val artFile = rootProject.layout.projectDirectory.file("branding/icon_2.png")
val iconFolder = layout.buildDirectory.dir("icons")
val appIcons by tasks.registering(JavaExec::class) {
    description = "Scales branding/icon_2.png into the exe's icon and the app's icon"
    classpath = files(sourceSets["main"].output.classesDirs, configurations.runtimeClasspath)
    mainClass.set("dittocad.desktop.AppIconKt")
    systemProperty("java.awt.headless", "true")
    val (art, out) = artFile to iconFolder // locals, so the configuration cache keeps the files rather than this script
    inputs.file(art)
    argumentProviders.add(CommandLineArgumentProvider { listOf(art.asFile.absolutePath, out.get().asFile.absolutePath) })
    outputs.dir(out)
    // Only what this run writes is there afterwards.
    doFirst { out.get().asFile.deleteRecursively() }
}

// The app's icon for the opening card, the title bar and the window.
tasks.processResources {
    from(appIcons) {
        include("app-icon.png")
        into("dittocad")
    }
}

tasks.test {
    // Off-screen rendering only: the tests draw into images and never open a window.
    systemProperty("java.awt.headless", "true")
}

/** Renders the window's content off-screen to images, without opening a window: `gradlew :dittocad-desktop:snapshot`. */
val snapshot by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Renders the app's window content and its opening card off-screen to build/snapshots."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set(appMain)
    val folder = layout.buildDirectory.dir("snapshots").get().asFile
    args("--snapshot", folder.resolve("app.png").path, "--select-hole", "--card", folder.resolve("card.png").path)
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

    @get:OutputFile
    abstract val archiveFile: RegularFileProperty

    @TaskAction
    fun merge() {
        val seen = HashSet<String>()
        ZipArchiveOutputStream(archiveFile.get().asFile).use { out ->
            val manifest = ZipArchiveEntry("META-INF/MANIFEST.MF")
            out.putArchiveEntry(manifest)
            out.write("Manifest-Version: 1.0\r\nMain-Class: ${mainClass.get()}\r\n\r\n".toByteArray())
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

/** A name for this build alone: the time it ran, written short. */
abstract class BuildStamp : ValueSource<String, ValueSourceParameters.None> {
    override fun obtain(): String = System.currentTimeMillis().toString(Character.MAX_RADIX)
}

// One stamp for the whole build, so the jar and the folder it goes in agree.
val buildStamp = providers.of(BuildStamp::class) {}

// The jar Launch4j wraps into the standalone .exe: the app and every runtime library, Skia in its Windows build only.
val fatJar by tasks.registering(MergeJars::class) {
    description = "Merges the app and its runtime libraries into the jar the exe wraps"
    val windowsOnly = configurations.runtimeClasspath.map { jars ->
        jars.filter { "skiko-awt-runtime-" !in it.name || "windows" in it.name }
    }
    jars.from(tasks.jar, windowsOnly)
    mainClass.set(appMain)
    // Named for what went into it, so each build's jar is a file of its own: an app already running keeps reading the
    // jar it started from while the next build writes another (owner report 93).
    archiveFile.set(layout.buildDirectory.file(buildStamp.map { "libs/dittoCAD-$it.jar" }))
    // Only this build's jar is kept here: the exe runs its own copy.
    val libs = layout.buildDirectory.dir("libs")
    doFirst {
        libs.get().asFile.listFiles { file -> file.name.startsWith("dittoCAD-") || file.name == "app-all.jar" }?.forEach { it.delete() }
    }
}

// `gradlew :dittocad-desktop:createExe`: Launch4j wraps the merged jar into build/launch4j/dittoCAD.exe, as for cardSTUDIO.
tasks.withType<DefaultLaunch4jTask> {
    dependsOn(fatJar, appIcons)
    setJarTask(fatJar.get())
    icon = iconFolder.get().file("dittoCAD.ico").asFile.absolutePath
    outfile = "${rootProject.name}.exe"
    mainClassName = appMain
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
    doLast {
        val keep = current.get()
        lib.get().asFile.listFiles { file -> file.name != keep }?.forEach { it.deleteRecursively() }
    }
}
