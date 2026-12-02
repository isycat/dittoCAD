package dittocad.desktop

import com.isycat.compose.ui.WindowsFileAssociation
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import dittocad.ui.FileForm
import dittocad.ui.FileOpeners
import java.io.File

/** An exe dittoCAD's files can be tied to, and where it was learned from. */
data class RunningExe(val file: File, val source: String)

/**
 * The exe of the dittoCAD running now, as the user starts it: the exe that launched it, where that says so (the
 * installed launcher sets [LAUNCHER_ENVIRONMENT]); else this process's own exe, which the portable exe is, since it runs
 * the JVM inside itself; else the packed exe the app image names ([PORTABLE_PROPERTY]), Launch4j's, or a jpackage
 * image's own launcher. A java.exe or anything in a temporary or unpacked-build folder is passed over: files tied to it
 * would open a bare JVM, or nothing once that folder is cleared. Null when it was started otherwise, as from Gradle,
 * where no double click could reach it. The launcher comes first: the image it starts is replaced with each build, and
 * files tied to that would open an old build, or nothing, after the next install.
 */
fun runningExe(
    property: (String) -> String? = System::getProperty,
    environment: (String) -> String? = System::getenv,
    process: () -> String? = { ProcessHandle.current().info().command().orElse(null) },
    isFile: (File) -> Boolean = File::isFile,
): RunningExe? {
    val passedOver = listOfNotNull(
        property("java.io.tmpdir"),
        environment("TEMP"),
        environment("TMP"),
        environment(CACHE_ENVIRONMENT),
    ).filter { it.isNotBlank() }.map { it.trimEnd('\\', '/').lowercase() + "\\" }
    fun usable(path: String): Boolean {
        val lower = path.replace('/', '\\').lowercase()
        return lower.substringAfterLast('\\') !in JAVA_EXES && passedOver.none { lower.startsWith(it) } && UNPACKED !in lower
    }
    return listOf(
        LAUNCHER_ENVIRONMENT to { environment(LAUNCHER_ENVIRONMENT) },
        "this process" to process,
        PORTABLE_PROPERTY to { property(PORTABLE_PROPERTY) },
        "launch4j.exefile" to { property("launch4j.exefile") },
        "jpackage.app-path" to { property("jpackage.app-path") },
    ).firstNotNullOfOrNull { (source, path) ->
        path()?.takeIf { it.isNotBlank() && usable(it) }?.let(::File)?.takeIf(isFile)?.let { RunningExe(it, source) }
    }
}

private val JAVA_EXES = setOf("java.exe", "javaw.exe", "java", "javaw")

/** The folder, beside it, the portable exe unpacks its builds in (tools/deploy/Portable.cs), as a path holds it. */
private const val UNPACKED = "\\dittocad builds\\"

/** What the portable exe unpacks its builds under instead of the folder beside it (tools/deploy/Portable.cs). */
private const val CACHE_ENVIRONMENT = "DITTOCAD_CACHE"

/** What the installed launcher (tools/deploy/Launcher.cs) names itself by to the app it starts. */
const val LAUNCHER_ENVIRONMENT = "DITTOCAD_EXE"

/** What the portable exe (tools/deploy/Portable.cs) names itself by to the app it starts. */
const val PORTABLE_PROPERTY = "dittocad.exe"

/**
 * dittoCAD's files on Windows, for the user alone: [exe] opens them on a double click, with dittoCAD's icon, where the
 * registry says so ([WindowsFileAssociation]). A choice the user made in "Open with" stays theirs: Windows keeps it apart
 * and lets no app change it, so where one names another app the offer stands, and taking them says how to change it.
 */
class WindowsFileOpeners(private val exe: File) : FileOpeners {
    private val associations = listOf(
        WindowsFileAssociation.Association(FileForm.PART.extension, "Isycat.dittoCAD.Document", "dittoCAD document", exe),
        WindowsFileAssociation.Association(FileForm.STEP.extension, STEP_TYPE, "STEP file", exe),
        WindowsFileAssociation.Association("stp", STEP_TYPE, "STEP file", exe),
        WindowsFileAssociation.Association(FileForm.STEPX.extension, "Isycat.dittoCAD.Stepx", "STEP file with a dittoCAD document", exe),
    )

    override fun opensThem(): Boolean = associations.flatMap(WindowsFileAssociation::entries).all { (key, name, data) ->
        val root = WinReg.HKEY_CURRENT_USER
        Advapi32Util.registryKeyExists(root, key) && Advapi32Util.registryValueExists(root, key, name) &&
            Advapi32Util.registryGetStringValue(root, key, name) == data
    } && chosenOtherwise().isEmpty()

    override fun takeThem() {
        associations.forEach { WindowsFileAssociation.ensure(it) }
        val others = chosenOtherwise()
        if (others.isNotEmpty()) {
            val named = others.joinToString(", ") { ".$it" }
            throw IllegalStateException(
                "Windows keeps your own choice of app for $named. Right-click such a file, Open with, Choose another app, " +
                    "pick dittoCAD and tick Always",
            )
        }
    }

    /** The extensions whose "Open with" choice, which Windows keeps per user, names an app other than dittoCAD's types. */
    private fun chosenOtherwise(): List<String> = associations.filter { association ->
        val key = "$EXPLORER_FILE_EXTS\\.${association.extension}\\UserChoice"
        val root = WinReg.HKEY_CURRENT_USER
        val chosen = runCatching {
            if (Advapi32Util.registryValueExists(root, key, "ProgId")) Advapi32Util.registryGetStringValue(root, key, "ProgId") else null
        }.getOrNull()
        chosen != null && chosen != association.progId
    }.map { it.extension }

    companion object {
        private const val STEP_TYPE = "Isycat.dittoCAD.Step"
        private const val EXPLORER_FILE_EXTS = "Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\FileExts"

        /** dittoCAD's files' openers where it runs from an exe on Windows, the only system it can ask yet; null elsewhere. */
        fun here(): FileOpeners? = runningExe()?.takeIf { System.getProperty("os.name").orEmpty().startsWith("Windows") }
            ?.also { println("file types: offered to ${it.file} (from ${it.source})") }
            ?.let { WindowsFileOpeners(it.file) }
    }
}
