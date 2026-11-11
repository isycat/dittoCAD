package dittocad.desktop

import com.isycat.compose.ui.WindowsFileAssociation
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import dittocad.ui.FileForm
import dittocad.ui.FileOpeners
import java.io.File

/**
 * The exe of the dittoCAD running now, as its launcher names it: Launch4j's, or a jpackage image's; null when it was
 * started otherwise, as from Gradle, where no double click could reach it.
 */
fun runningExe(): File? = (System.getProperty("launch4j.exefile") ?: System.getProperty("jpackage.app-path"))
    ?.let(::File)?.takeIf { it.isFile }

/**
 * dittoCAD's files on Windows, for the user alone: [exe] opens them on a double click, with dittoCAD's icon, where the
 * registry says so ([WindowsFileAssociation]). A choice the user made in "Open with" stays theirs: Windows keeps it apart.
 */
class WindowsFileOpeners(private val exe: File) : FileOpeners {
    private val associations = listOf(
        WindowsFileAssociation.Association(FileForm.PART.extension, "Isycat.dittoCAD.Document", "dittoCAD document", exe),
        WindowsFileAssociation.Association(FileForm.STEPX.extension, "Isycat.dittoCAD.Stepx", "STEP file with a dittoCAD document", exe),
    )

    override fun opensThem(): Boolean = associations.flatMap(WindowsFileAssociation::entries).all { (key, name, data) ->
        val root = WinReg.HKEY_CURRENT_USER
        Advapi32Util.registryKeyExists(root, key) && Advapi32Util.registryValueExists(root, key, name) &&
            Advapi32Util.registryGetStringValue(root, key, name) == data
    }

    override fun takeThem() {
        associations.forEach { WindowsFileAssociation.ensure(it) }
    }

    companion object {
        /** dittoCAD's files' openers where it runs from an exe on Windows, the only system it can ask yet; null elsewhere. */
        fun here(): FileOpeners? = runningExe()?.takeIf { System.getProperty("os.name").orEmpty().startsWith("Windows") }
            ?.let(::WindowsFileOpeners)
    }
}
