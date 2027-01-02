package dittocad.packing

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ComponentIdentifier
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.util.zip.ZipFile

/** What parts a licence of the list from the next, and its name from its text in it: read by dittocad.ui.licencesIn. */
private const val SEPARATOR = '\u001E'

/**
 * Writes the licences of what others made and the app is packed with, which its About dialog shows: one for each line of
 * config/licences/third-party.txt that covers something packed. What is packed is what the build resolved
 * ([libraries]), so a library no line covers fails the build rather than being shipped with its terms unsaid.
 */
abstract class Licences : DefaultTask() {
    /** Each library file packed: its name as the lines cover it (`group:name`, ` ` and its version), a tab, its path. */
    @get:Input
    abstract val libraries: ListProperty<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val libraryFiles: ConfigurableFileCollection

    /** What is packed besides libraries, by the names the lines give it (`file:jetbrains-mono`). */
    @get:Input
    abstract val also: SetProperty<String>

    /** The Java runtime's licences, a folder for each module, and the modules packed; none where no runtime is. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val runtimeLegal: ConfigurableFileCollection

    @get:Input
    abstract val modules: SetProperty<String>

    /** Licences written elsewhere in the build in this task's own form, added as they are ([CrateLicences]). */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val written: ConfigurableFileCollection

    /** config/licences: the list and the texts it names. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val texts: DirectoryProperty

    @get:Input
    abstract val includedLines: ListProperty<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val includedTexts: ConfigurableFileCollection

    @get:OutputFile
    abstract val output: RegularFileProperty

    /** What [configuration] resolves to is packed, this build's own modules aside. */
    fun packs(configuration: Configuration) {
        val others = configuration.incoming.artifactView { componentFilter { nameOf(it) != null } }.artifacts
        libraries.addAll(others.resolvedArtifacts.map { all -> all.map { "${nameOf(it.id.componentIdentifier)}\t${it.file.path}" } })
        libraryFiles.from(others.artifactFiles)
    }

    @TaskAction
    fun write() {
        val folder = texts.get().asFile
        val included = buildMap<String, File> {
            includedTexts.asFileTree.visit {
                if (!isDirectory) put(relativePath.pathString, file)
            }
        }
        val extra = includedLines.get().map { Line.of(it) }
        for (line in extra) {
            val absent = line.texts - included.keys
            if (absent.isNotEmpty()) throw GradleException("Missing licence texts for ${line.name}: $absent")
        }
        val lines = extra + folder.resolve("third-party.txt").readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.map { Line.of(it) }
        val used = LinkedHashMap<Line, MutableMap<String, MutableSet<File>>>()
        val missing = sortedSetOf<String>()
        fun pack(name: String, file: File?) {
            val line = lines.firstOrNull { it.covers(name.substringBefore(' ')) }
            if (line == null) missing += name else used.getOrPut(line) { sortedMapOf() }.getOrPut(name) { LinkedHashSet() }.addAll(listOfNotNull(file))
        }
        for (library in libraries.get()) pack(library.substringBefore('\t'), File(library.substringAfter('\t')))
        for (name in also.get()) pack(name, null)
        if (missing.isNotEmpty()) {
            throw GradleException("No line of config/licences/third-party.txt covers what is packed:\n" + missing.joinToString("\n") { "  $it" })
        }
        fun resolve(name: String) = included[name] ?: folder.resolve(name)
        val all = used.map { (line, packed) -> line.name to textOf(line, packed, ::resolve) } +
            listOfNotNull(runtime()) + written.files.flatMap { licencesIn(it.readText()) }
        output.get().asFile.writeText(all.sortedBy { it.first.lowercase() }.joinToString("") { (name, text) -> licence(name, text) })
    }

    private fun textOf(line: Line, packed: Map<String, Set<File>>, resolve: (String) -> File): String {
        val jars = packed.values.flatten().filter { it.extension in ARCHIVES }.sortedBy { it.name }
        val found = LinkedHashSet<String>()
        for (text in line.texts) {
            if (text == IN_JARS) jars.forEach { found += textsIn(it, LICENCE) } else found += resolve(text).readText().trim('\n', '\r')
        }
        jars.forEach { found += textsIn(it, NOTICE) }
        if (found.isEmpty()) throw GradleException("No licence text for ${line.what}")
        val head = "${line.what}\nLicence: ${line.licence}\nFrom: ${line.from}\n" +
            packed.keys.filter { !it.startsWith("file:") }.let { if (it.isEmpty()) "" else "Holds: ${it.joinToString(", ")}\n" }
        return (listOf(head.trimEnd()) + found).joinToString(RULE)
    }

    private fun runtime(): Pair<String, String>? {
        val modules = this.modules.get().sorted()
        if (modules.isEmpty()) return null
        val legal = runtimeLegal.singleFile
        val found = LinkedHashSet<String>()
        for (module in modules) {
            val files = legal.resolve(module).listFiles().orEmpty().sortedWith(compareBy({ it.name != "LICENSE" }, { it.name }))
            if (files.isEmpty()) throw GradleException("The Java runtime's licences are not in $legal/$module")
            files.mapTo(found) { it.readText().trim('\n', '\r') }
        }
        // A JDK whose files point at java.base's by their text rather than by a link.
        found.removeIf { it.startsWith("Please see ") }
        return "Java runtime" to (listOf("Java runtime (OpenJDK)\nHolds: ${modules.joinToString(", ")}") + found).joinToString(RULE)
    }

    private class Line(val covers: List<Regex>, val what: String, val licence: String, val from: String, val texts: List<String>) {
        /** What the list calls it: the words before who made it and what it holds, which the text begins with. */
        val name = what.split(" (", ", ", ": ").first()

        fun covers(name: String) = covers.any { it.matches(name) }

        companion object {
            fun of(line: String): Line {
                val fields = line.split("|").map { it.trim() }
                if (fields.size != FIELDS) throw GradleException("A line of third-party.txt has $FIELDS fields: $line")
                val patterns = fields[0].split(" ").map { glob -> Regex(glob.split("*").joinToString(".*", transform = Regex::escape)) }
                return Line(patterns, fields[1], fields[2], fields[3], fields[4].split(" "))
            }
        }
    }

    private companion object {
        const val FIELDS = 5

        /** In place of a text's name: the licences inside the libraries themselves. */
        const val IN_JARS = "*"
        val ARCHIVES = setOf("jar", "klib")
        val NOTICE = Regex("(?i)NOTICE(-[a-z0-9-]+)?([.](txt|md))?")
        val LICENCE = Regex("(?i)(.*[-.])?LICENSE([-.](txt|md))?")
        val RULE = "\n\n${"-".repeat(80)}\n\n"

        fun textsIn(jar: File, name: Regex): List<String> = ZipFile(jar).use { zip ->
            zip.entries().asSequence().filter { !it.isDirectory && name.matches(it.name.substringAfterLast('/')) }.sortedBy { it.name }
                .map { zip.getInputStream(it).readBytes().decodeToString().trim('\n', '\r') }.toList()
        }

        /** The name [id] is covered by; null for this build's own modules. */
        fun nameOf(id: ComponentIdentifier): String? = when (id) {
            is ModuleComponentIdentifier -> "${id.group}:${id.module} ${id.version}"
            is ProjectComponentIdentifier -> id.build.buildPath.removePrefix(":").takeIf { it.isNotEmpty() }?.let { "$it:${id.projectName}" }
            else -> id.displayName
        }
    }
}

internal fun licencesIn(list: String): List<Pair<String, String>> =
    list.split(SEPARATOR).drop(1).map { it.substringBefore('\n') to it.substringAfter('\n').trimEnd('\n') }

internal fun licence(name: String, text: String) = "$SEPARATOR$name\n$text\n"

private fun ProviderFactory.revision(folder: File, ref: String) = exec {
    commandLine("git", "-C", folder, "rev-parse", "--verify", ref)
}.standardOutput.asText.map { it.trim() }

private fun ProviderFactory.pinned(directory: Directory) = with(directory.asFile) {
    revision(parentFile, "HEAD:$name").zip(revision(this, "HEAD")) { pin, head ->
        check(pin == head) { "$name is at $head but the build needs $pin. Run git submodule update --init --recursive." }
        pin
    }
}

private fun traceLines(text: String, editor: String, kernel: String): List<String> {
    val rows = text.lineSequence().filter { it.startsWith("part |") || it.startsWith("module |") }
        .map { it.split('|').map(String::trim) }.toList()
    fun notice(what: String, covers: String, name: String? = null, commit: String? = null): String {
        val row = rows.single { it[1] == what && (name == null || it[2] == name) }
        val files = row[6].split(' ').joinToString(" ") {
            if (it == "LICENSE" || it.startsWith("kernel/")) it else "third-party/licenses/$it"
        }
        val source = row[5].split(' ').mapIndexed { index, url ->
            if (index == 0 && commit != null) "$url/tree/$commit" else url
        }.joinToString(" ")
        return "$covers | ${row[2]}: ${row[3]} | ${row[4]} | $source | $files"
    }
    val renderer = "com.isycat:ditto3d-renderer*"
    return listOf(
        notice("this repository", "dittoTRACE:dittotrace-app dittoTRACE:dittotrace-painting", commit = editor),
        notice("kernel/", "dittoTRACE:kernel:dittotrace-* kernel:dittotrace-* dittoTRACE-kernel:dittotrace-*", commit = kernel),
        notice("dittotrace-desktop/icons/, TraceMark.kt", "file:trace-mark"),
        notice(renderer, renderer),
        notice("wgpu-native", "file:trace-rust", "Rust"),
        notice("wgpu-native", "file:trace-packages", "Rust packages"),
    )
}

/** Read the notices from the same checkout as the circuit editor and its kernel. */
fun Licences.traceNotices(trace: Directory) {
    val providers = project.providers
    val commits = providers.pinned(trace).zip(providers.pinned(trace.dir("kernel"))) { editor, kernel -> editor to kernel }
    val notices = providers.fileContents(trace.file("third-party/third-party.txt")).asText.zip(commits) { text, (editor, kernel) ->
        traceLines(text, editor, kernel)
    }
    includedLines.addAll(notices)
    includedTexts.from(
        trace.asFileTree.matching {
            include("LICENSE", "kernel/REUSE.toml", "kernel/LICENSES/*.txt", "third-party/licenses/**")
        },
    )
}

/** Registers `licences`, which writes the list of what [packed] resolves to into build/licences/licences.txt. */
fun Project.licences(vararg packed: Configuration, more: Licences.() -> Unit = {}) = tasks.register("licences", Licences::class.java) {
    description = "Writes the licences of what the app is packed with, for its About dialog"
    texts.set(rootProject.layout.projectDirectory.dir("config/licences"))
    output.set(layout.buildDirectory.file("licences/licences.txt"))
    packed.forEach(::packs)
    more()
}
