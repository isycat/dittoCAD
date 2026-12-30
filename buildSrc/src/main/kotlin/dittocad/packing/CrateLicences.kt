package dittocad.packing

import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject

/**
 * Writes the licences of the Rust libraries linked into a native library built here, as cargo resolves them for [target],
 * as one licence of [Licences]' list: each text once, under the names of the libraries it is for.
 */
abstract class CrateLicences : DefaultTask() {
    @get:Inject
    abstract val exec: ExecOperations

    /** The source built, with its Cargo.toml; what it links is what its lock file says. */
    @get:Internal
    abstract val source: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val lock: RegularFileProperty

    @get:Input
    abstract val target: Property<String>

    @get:Input
    abstract val title: Property<String>

    @get:Internal
    abstract val cargo: Property<String>

    /** The licence of Rust's own standard library, linked in as well. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val rust: RegularFileProperty

    @get:OutputFile
    abstract val output: RegularFileProperty

    @TaskAction
    fun write() {
        val out = ByteArrayOutputStream()
        exec.exec {
            workingDir(source)
            commandLine(cargo.get(), "metadata", "--quiet", "--locked", "--format-version", "1", "--filter-platform", target.get())
            standardOutput = out
        }
        val said = JsonSlurper().parseText(out.toString(Charsets.UTF_8)).map()
        val packages = said["packages"].list().associateBy { it["id"] as String }
        val resolve = said["resolve"].map()
        val nodes = resolve["nodes"].list().associateBy { it["id"] as String }
        // What the library links: its dependencies, theirs and so on, those that only build or test it aside.
        val linked = LinkedHashSet<String>()
        val next = ArrayDeque(listOf(resolve["root"] as String))
        while (next.isNotEmpty()) {
            val id = next.removeFirst()
            if (!linked.add(id)) continue
            nodes.getValue(id)["deps"].list().filter { dep -> dep["dep_kinds"].list().any { it["kind"] == null } }.mapTo(next) { it["pkg"] as String }
        }
        val texts = LinkedHashMap<String, MutableList<String>>()
        texts.getOrPut(rust.get().asFile.readText().trim()) { ArrayList() } += "Rust standard library (MIT OR Apache-2.0)"
        for (crate in linked.map(packages::getValue).filter { it["targets"].list().none { t -> "proc-macro" in t["kind"] as List<*> } }.sortedBy { it["name"] as String }) {
            val name = "${crate["name"]} ${crate["version"]} (${crate["license"] ?: "see its licence"})"
            val found = textsOf(File(crate["manifest_path"] as String).parentFile)
            val said = found.ifEmpty { listOf("Its licence as it names it: ${crate["license"]}. Its source: ${crate["repository"]}") }
            for (text in said) texts.getOrPut(text) { ArrayList() } += name
        }
        val rule = "-".repeat(80)
        output.get().asFile.writeText(
            licence(title.get(), title.get() + texts.entries.joinToString("") { (text, names) -> "\n\n$rule\n\n${names.joinToString("\n")}\n\n$text" }),
        )
    }

    /** The licences beside a library's manifest, or in the folder of the workspace it is part of: MIT's alone where it may be chosen. */
    private fun textsOf(folder: File): List<String> {
        val holds = generateSequence(folder, File::getParentFile).take(WORKSPACE_DEPTH)
            .map { it.listFiles { file -> file.isFile && LICENCE.containsMatchIn(file.name) }.orEmpty().sortedBy(File::getName) }
            .firstOrNull { it.isNotEmpty() }.orEmpty()
        val notices = holds.filter { it.name.startsWith("NOTICE", ignoreCase = true) }
        val mit = holds.filter { "MIT" in it.name.uppercase() }
        return (mit.ifEmpty { holds - notices.toSet() } + notices).map { it.readText().trim() }.distinct()
    }

    private companion object {
        const val WORKSPACE_DEPTH = 3
        val LICENCE = Regex("(?i)^(licen[cs]e|copying|notice|unlicense)")
    }
}

@Suppress("UNCHECKED_CAST")
private fun Any?.map() = this as Map<String, Any?>

@Suppress("UNCHECKED_CAST")
private fun Any?.list() = this as List<Map<String, Any?>>
