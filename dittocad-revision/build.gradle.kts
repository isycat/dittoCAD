import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import java.io.ByteArrayOutputStream
import java.io.OutputStream

// The commit a build is made from, apart from the interface that shows it: the file written for each commit is this
// module's only source, so a new commit compiles it alone. The value is no constant, so the modules using it see no
// change in what they compile against and are not compiled again for it.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// The commit's short hash and its time in UTC, and a plus where the worktree has edits not committed; empty where there
// is no git to ask. Read by git when the file is written, never while the build is configured, so a new commit leaves
// the configuration cache standing.
abstract class Revision : ValueSource<String, Revision.Parameters> {
    interface Parameters : ValueSourceParameters {
        val root: DirectoryProperty
    }

    @get:Inject
    abstract val exec: ExecOperations

    private fun git(vararg args: String): String = runCatching {
        val out = ByteArrayOutputStream()
        exec.exec {
            commandLine("git", "-C", parameters.root.get().asFile.path, *args)
            environment("TZ", "UTC")
            standardOutput = out
            errorOutput = OutputStream.nullOutputStream()
            isIgnoreExitValue = true
        }
        out.toString().trim()
    }.getOrDefault("")

    override fun obtain(): String {
        val hash = git("rev-parse", "--short=8", "HEAD")
        if (hash.isEmpty()) return ""
        val time = git("show", "-s", "--format=%cd", "--date=format-local:%Y-%m-%d %H:%M", "HEAD")
        val edited = if (git("status", "--porcelain", "--untracked-files=no").isEmpty()) "" else "+"
        return "$hash$edited · $time UTC"
    }
}

val revision = providers.of(Revision::class) { parameters.root.set(rootProject.layout.projectDirectory) }

// The release's version, `-PreleaseVersion=<x.y.z>` as the release workflow gives it; empty (or not given) for every other build, which
// is then never updated by a release (docs/updates.md).
val releaseVersion = providers.gradleProperty("releaseVersion").orElse("")

// The number of the release being made, in gradle.properties alone: a release must be it, any other build is its development build.
val nextVersion = providers.gradleProperty("dittocad.version")

val generateRevision by tasks.registering {
    description = "Writes BuildRevision.kt: the commit this build is made from, and the release it is"
    val out = layout.buildDirectory.file("generated/revision/dittocad/revision/BuildRevision.kt")
    val label = revision
    val version = releaseVersion
    val next = nextVersion
    inputs.property("version", version)
    inputs.property("next", next)
    outputs.file(out)
    outputs.upToDateWhen { false }
    doLast {
        val released = version.get()
        if (released.isNotEmpty() && released != next.get()) {
            throw GradleException("the release $released is not the version in gradle.properties, ${next.get()}")
        }
        val commit = label.get().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
        val shown = released.ifEmpty { "${next.get()}-dev$commit" }
        val text = "package dittocad.revision\n\n" +
            "/** The commit this build is made from and its time, written by the build; empty where it could not be read. */\n" +
            "val BUILD_REVISION: String = \"${label.get()}\"\n\n" +
            "/** The release this build is, as 1.4.0; empty where it is none, as every build but a release's. */\n" +
            "val BUILD_VERSION: String = \"$released\"\n\n" +
            "/** The version About shows: a release's number, else the next release's as a development build, with the commit. */\n" +
            "val BUILD_LABEL: String = \"$shown\"\n"
        // Written only where it changed, so the same commit built again compiles nothing.
        val file = out.get().asFile
        if (!file.isFile || file.readText() != text) {
            file.parentFile.mkdirs()
            file.writeText(text)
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
    }
}
