package dittocad.desktop

import dittocad.model.exchange.MeshFile
import dittocad.model.exchange.MeshForm
import dittocad.ui.OffWindow
import dittocad.ui.SentFile
import dittocad.ui.Slicer
import dittocad.ui.SlicerLaunch
import dittocad.ui.SlicerLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.net.URI

/** Where a mesh is written for a slicer: off the window's thread, counted as work it handed off ([OffWindow]). */
private val writing = OffWindow.counted(Dispatchers.IO)

/**
 * How the desktop hands a mesh to a slicer: written to [sent], the user's `.dittocad/slicer`, in place of the file sent
 * before it (only the last file sent is kept; one a slicer still holds open stays until the next send), then opened by
 * the slicer's program, run with its arguments, or by the system for an address. Its built-in slicers are
 * Bambu Studio, OrcaSlicer, PrusaSlicer and UltiMaker Cura where each installs on this system. A `*` in a program's path
 * stands for any one folder or file name, the last in order taken, as Cura's folder carries its version.
 */
class DesktopSlicers(
    private val system: String = System.getProperty("os.name").orEmpty(),
    private val sent: File = File(System.getProperty("user.home"), ".dittocad${File.separator}slicer"),
    private val path: String = System.getenv("PATH").orEmpty(),
) : SlicerLauncher {
    /** The program started last to open a file sent, as a check waits for its own slicer to end; null before any. */
    @Volatile
    var started: Process? = null
        private set

    override val builtIns: List<Slicer> get() = when {
        system.startsWith("Windows") -> listOf(
            Slicer("Bambu Studio", """"C:\Program Files\Bambu Studio\bambu-studio.exe" "${'$'}file""""),
            Slicer("OrcaSlicer", """"C:\Program Files\OrcaSlicer\orca-slicer.exe" "${'$'}file""""),
            Slicer("PrusaSlicer", """"C:\Program Files\Prusa3D\PrusaSlicer\prusa-slicer.exe" "${'$'}file""""),
            Slicer("UltiMaker Cura", """"C:\Program Files\UltiMaker Cura *\UltiMaker-Cura.exe" "${'$'}file""""),
        )
        system.startsWith("Mac") -> listOf(
            Slicer("Bambu Studio", """open -a "BambuStudio" "${'$'}file""""),
            Slicer("OrcaSlicer", """open -a "OrcaSlicer" "${'$'}file""""),
            Slicer("PrusaSlicer", """open -a "PrusaSlicer" "${'$'}file""""),
            Slicer("UltiMaker Cura", """open -a "UltiMaker Cura" "${'$'}file""""),
        )
        else -> listOf(
            Slicer("Bambu Studio", """bambu-studio "${'$'}file""""),
            Slicer("OrcaSlicer", """orca-slicer "${'$'}file""""),
            Slicer("PrusaSlicer", """prusa-slicer "${'$'}file""""),
            Slicer("UltiMaker Cura", """UltiMaker-Cura "${'$'}file""""),
        )
    }

    override fun found(template: String): Boolean? {
        val program = SlicerLaunch.programOf(template) ?: return null
        // macOS opens an application by its name; whether it is there, only opening it tells.
        if (program == "open" && system.startsWith("Mac")) return null
        return resolved(program) != null
    }

    override suspend fun send(file: MeshFile, form: MeshForm, slicer: Slicer) = withContext(writing) {
        sent.listFiles()?.forEach { it.deleteRecursively() }
        check(sent.mkdirs() || sent.isDirectory) { "the directory $sent could not be made" }
        // A file of the same name a slicer still holds open is not written over: the new one takes a number.
        val written = generateSequence(1) { it + 1 }.map { n -> File(sent, "${file.name}${if (n == 1) "" else "-$n"}.${form.extension}") }
            .first { !it.exists() }
        written.writeBytes(file.bytes)
        when (val launch = SlicerLaunch.of(slicer.launch, SentFile(written.absolutePath, written.toURI().toString()))) {
            is SlicerLaunch.Address -> {
                check(Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    "this system cannot open addresses"
                }
                Desktop.getDesktop().browse(URI(launch.address))
            }
            is SlicerLaunch.Program -> {
                val program = launch.words.firstOrNull() ?: error("${slicer.name} has nothing to start; set it in Settings")
                val found = resolved(program) ?: error("$program is not on this computer; set ${slicer.name} in Settings")
                ProcessBuilder(listOf(found) + launch.words.drop(1))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                    .also { started = it }
            }
        }
        Unit
    }

    /** Where [program] is: a path, any `*` in it matched, or a name found on the system's search path; null where neither. */
    fun resolved(program: String): String? {
        if (!program.contains('/') && !program.contains('\\')) {
            return path.split(File.pathSeparatorChar).filter { it.isNotBlank() }.flatMap { folder ->
                listOf(program, "$program.exe").map { File(folder, it) }
            }.firstOrNull { it.isFile }?.absolutePath
        }
        val parts = program.split('/', '\\')
        var at = listOf(File(parts.first().ifEmpty { File.separator }.let { if (it.endsWith(":")) "$it\\" else it }))
        parts.drop(1).filter { it.isNotEmpty() }.forEach { part ->
            at = if ('*' in part) {
                val pattern = Regex(part.split('*').joinToString(".*") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
                at.flatMap { folder -> folder.listFiles().orEmpty().filter { pattern.matches(it.name) }.sortedBy { it.name } }
            } else {
                at.map { File(it, part) }
            }
        }
        return at.lastOrNull { it.isFile }?.absolutePath
    }
}
