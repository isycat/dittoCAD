package dittocad.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * On Linux, slicers are found from the application entries (the user's, the system's, Flatpak's), then commands on the
 * search path, then AppImages, each started as its entry says with the file where the entry takes one.
 */
class LinuxSlicersTest {
    private val root = Files.createTempDirectory("linux-slicers").toFile()
    private val home = File(root, "home")

    private fun file(path: String, text: String = "") = File(root, path).apply {
        parentFile.mkdirs()
        writeText(text)
    }

    private fun entry(name: String, exec: String) = "[Desktop Entry]\nType=Application\nName=$name\nExec=$exec\n"

    private fun found(path: String = "") = LinuxSlicers(
        mapOf(
            "HOME" to home.absolutePath,
            "PATH" to path,
            "XDG_DATA_DIRS" to listOf("usr/share", "flatpak/exports/share").joinToString(File.pathSeparator) { File(root, it).path },
        ),
    ).found().associate { it.name to it.launch }

    @Test
    fun entriesFlatpaksCommandsAndAppImagesAreEachFound() {
        val bin = file("usr/bin/prusa-slicer").parentFile
        file("usr/share/applications/PrusaSlicer.desktop", entry("PrusaSlicer", "prusa-slicer %F"))
        file(
            "flatpak/exports/share/applications/com.bambulab.BambuStudio.desktop",
            entry("Bambu Studio", "flatpak run --file-forwarding com.bambulab.BambuStudio @@ %F @@"),
        )
        file("usr/bin/flatpak")
        file("usr/bin/superslicer")
        file("home/Applications/OrcaSlicer_Linux_V2.1.0.AppImage")
        val orca = file("home/Applications/OrcaSlicer_Linux_V2.3.0.AppImage")
        file("usr/share/applications/gimp.desktop", entry("GIMP", "gimp %U"))
        assertEquals(
            mapOf(
                "Bambu Studio" to "flatpak run --file-forwarding com.bambulab.BambuStudio @@ \"\$file\" @@",
                "OrcaSlicer" to "\"${orca.absolutePath}\" \"\$file\"",
                "PrusaSlicer" to "prusa-slicer \"\$file\"",
                "SuperSlicer" to "\"${File(bin, "superslicer").absolutePath}\" \"\$file\"",
            ),
            found(bin.absolutePath),
        )
    }

    @Test
    fun anEntryWhoseProgramIsGoneOrThatTakesNoFileIsHandled() {
        file("usr/share/applications/cura.desktop", entry("UltiMaker Cura", "${root.absolutePath}/opt/cura/UltiMaker-Cura"))
        assertEquals(emptyMap(), found(), "its program is not there")
        file("opt/cura/UltiMaker-Cura")
        assertEquals(
            mapOf("UltiMaker Cura" to "${root.absolutePath}/opt/cura/UltiMaker-Cura \"\$file\""),
            found(),
            "the file added at the end",
        )
    }
}
