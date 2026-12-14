package dittocad.desktop

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import dittocad.ui.Slicer
import java.io.File

/**
 * The slicers installed on a Windows computer, on any drive, read from what their installers register: the programs
 * list (the Uninstall keys, for every user and this one, 64-bit and 32-bit), App Paths, the address schemes they claim
 * (`bambustudio:`, `prusaslicer:`, `orcaslicer:`, `cura:`) and the programs that open 3MF, STL and the other mesh files.
 * A program is told for which slicer it is by its file name, or, in the programs list, by the slicer's name there; only a
 * program that is there is kept, the newest where a slicer is installed more than once (Cura keeps each version in a
 * folder of its own).
 *
 * Each is started with its program and the file's path: an address scheme cannot open a file on this computer.
 * Bambu Studio's and PrusaSlicer's schemes download a model from the web, and only from their own sites (Bambu Studio's
 * `bambustudio://open?file=` from MakerWorld's; PrusaSlicer's `prusaslicer://open?file=` only from printables.com and
 * thingiverse.com), and what each scheme runs is that same program with the address as its argument. So the scheme is
 * read only to find the program.
 */
class WindowsSlicers(private val registry: Registry = WindowsRegistry, private val exists: (String) -> Boolean = { File(it).isFile }) :
    SlicerFinder {
    /** The slicers found, in [KNOWN_SLICERS]' order, each started by its program with the file. */
    override fun found(): List<Slicer> {
        val programs = uninstallEntries() + appPaths() + schemes() + fileOpeners()
        return KNOWN_SLICERS.mapNotNull { known ->
            programs.filter { it.first == known }.map { it.second }.filter(exists).distinctBy { it.lowercase() }
                .maxWithOrNull(NEWEST)?.let { Slicer(known.name, "\"$it\" \"\$file\"") }
        }
    }

    private fun uninstallEntries() = UNINSTALL.flatMap { key -> registry.subkeys(key).flatMap { uninstallEntry("$key\\$it") } }

    /** The programs a programs list entry [at] names for a slicer: its icon's program, and its own in its folders. */
    private fun uninstallEntry(at: String): List<Pair<KnownSlicer, String>> {
        val name = registry.value(at, "DisplayName")?.trim() ?: return emptyList()
        val iconFile = registry.value(at, "DisplayIcon")?.let(::iconFile)
        val icon = iconFile?.takeIf { it.endsWith(".exe", ignoreCase = true) }
        val named = KNOWN_SLICERS.firstOrNull { it.listed.containsMatchIn(name) }
        val iconProgram = icon?.let { program -> (known(program) ?: named)?.let { it to program } }
        val folders = listOfNotNull(
            registry.value(at, "InstallLocation")?.trim('"', ' ')?.takeIf { it.isNotEmpty() },
            iconFile?.let(::folderOf),
            registry.value(at, "UninstallString")?.let { programsIn(it).firstOrNull() }?.let(::folderOf),
        ).distinct()
        val inFolders = named?.let { slicer -> folders.flatMap { folder -> slicer.windows.map { slicer to inFolder(folder, it) } } }
        return listOfNotNull(iconProgram) + inFolders.orEmpty()
    }

    private fun appPaths() = KNOWN_SLICERS.flatMap { known -> known.windows.flatMap { appPathsOf(known, it) } }

    private fun appPathsOf(known: KnownSlicer, program: String) = ROOTS.mapNotNull { registry.value("$it\\$APP_PATHS\\$program", "") }
        .flatMap { path -> programsIn(path).ifEmpty { listOf(expanded(path).trim('"')) } }.map { known to it }

    private fun schemes() = CLASSES.flatMap { classes -> SCHEMES.mapNotNull { command(classes, it) } }.flatMap(::identified)

    private fun fileOpeners() = EXTENSIONS.flatMap { extension ->
        val progIds = progIdsOpening(extension)
        val applications = registry.valueNames("$EXPLORER_EXTS\\$extension\\OpenWithList")
            .mapNotNull { registry.value("$EXPLORER_EXTS\\$extension\\OpenWithList", it) }
            .filter { it.endsWith(".exe", ignoreCase = true) }
        val names = progIds + applications.map { "Applications\\$it" }
        CLASSES.flatMap { classes -> names.mapNotNull { command(classes, it) } }.flatMap(::identified)
    }

    /** The program ids that open [extension]'s files: the system's and the user's, the one the user chose too. */
    private fun progIdsOpening(extension: String): List<String> {
        val explorer = "$EXPLORER_EXTS\\$extension"
        val ofClasses = CLASSES.flatMap { classes ->
            listOfNotNull(registry.value("$classes\\$extension", "")) + registry.valueNames("$classes\\$extension\\OpenWithProgids")
        }
        val ofUser = registry.valueNames("$explorer\\OpenWithProgids") + listOfNotNull(registry.value("$explorer\\UserChoice", "ProgId"))
        return (ofClasses + ofUser).filter { it.isNotBlank() }.distinct()
    }

    private fun command(classes: String, name: String) = registry.value("$classes\\$name\\shell\\open\\command", "")

    /** Each program in [command] that is a known slicer's: a scheme's command may run a helper that runs the slicer. */
    private fun identified(command: String): List<Pair<KnownSlicer, String>> =
        programsIn(command).mapNotNull { program -> known(program)?.let { it to program } }

    private fun known(program: String): KnownSlicer? {
        val name = program.substringAfterLast('\\').substringAfterLast('/')
        return KNOWN_SLICERS.firstOrNull { known -> known.windows.any { it.equals(name, ignoreCase = true) } }
    }

    /** The file a programs list's icon is in, as `C:\…\slicer.exe,0` or `C:\…\slicer.ico`. */
    private fun iconFile(icon: String): String = expanded(icon).trim().trim('"').replace(Regex(""",\s*-?\d+$"""), "").trim('"')

    /** The folder a Windows [path] is in, read as Windows reads it on any system, or null where it names none. */
    private fun folderOf(path: String): String? = path.substringBeforeLast('\\', "").takeIf { it.isNotEmpty() }

    /** The Windows path of [file] in [folder], one `\` between them however the folder ends. */
    private fun inFolder(folder: String, file: String): String = "${folder.trimEnd('\\', '/')}\\$file"

    /** The programs a command names: each `X:\…\name.exe`, quoted or not. */
    private fun programsIn(command: String): List<String> = PROGRAM.findAll(expanded(command)).map { it.value.trim() }.toList()

    private fun expanded(text: String) = VARIABLE.replace(text) { System.getenv(it.groupValues[1]) ?: it.value }

    /** What is read of the registry, keys named from their root, as `HKLM\SOFTWARE\…`; a value named "" is the key's own. */
    interface Registry {
        fun subkeys(key: String): List<String>

        fun valueNames(key: String): List<String>

        fun value(key: String, name: String): String?
    }

    /** Windows' registry, read only, through its own API; a key or value that is not there reads as none. */
    object WindowsRegistry : Registry {
        override fun subkeys(key: String): List<String> =
            read(key, emptyList()) { root, path -> Advapi32Util.registryGetKeys(root, path).toList() }

        override fun valueNames(key: String): List<String> =
            read(key, emptyList()) { root, path -> Advapi32Util.registryGetValues(root, path).keys.toList() }

        override fun value(key: String, name: String): String? =
            read(key, null) { root, path -> Advapi32Util.registryGetValues(root, path)[name] as? String }

        private fun <T> read(key: String, none: T, reading: (WinReg.HKEY, String) -> T): T {
            val root = when (key.substringBefore('\\')) {
                "HKLM" -> WinReg.HKEY_LOCAL_MACHINE
                "HKCU" -> WinReg.HKEY_CURRENT_USER
                else -> return none
            }
            return runCatching { reading(root, key.substringAfter('\\')) }.getOrDefault(none)
        }
    }

    companion object {
        private val ROOTS = listOf("HKCU", "HKLM")
        private val UNINSTALL = listOf(
            "HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
            "HKLM\\SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
            "HKCU\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
            "HKCU\\SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
        )
        private const val APP_PATHS = "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\App Paths"
        private val CLASSES = listOf("HKCU\\SOFTWARE\\Classes", "HKLM\\SOFTWARE\\Classes")
        private const val EXPLORER_EXTS = "HKCU\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Explorer\\FileExts"
        private val SCHEMES = listOf("bambustudio", "orcaslicer", "prusaslicer", "cura", "superslicer")
        private val EXTENSIONS = listOf(".3mf", ".stl", ".obj", ".amf", ".step", ".stp", ".gcode")
        private val PROGRAM = Regex("""[A-Za-z]:\\[^"*?<>|:]*?\.exe(?=$|["\s])""", RegexOption.IGNORE_CASE)
        private val VARIABLE = Regex("%([^%]+)%")
    }
}
