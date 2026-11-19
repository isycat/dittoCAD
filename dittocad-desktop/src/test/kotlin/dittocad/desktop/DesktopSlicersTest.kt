package dittocad.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A slicer's program is found by its path, a `*` in it matching any name, the last in order, or by its name on the search path. */
class DesktopSlicersTest {
    private val root = Files.createTempDirectory("slicers").toFile()

    private fun exe(path: String) = File(root, path).apply {
        parentFile.mkdirs()
        writeText("")
    }

    @Test
    fun aStarInThePathTakesTheLastMatchAsCurasVersionedFolderIs() {
        exe("UltiMaker Cura 5.7.0/UltiMaker-Cura.exe")
        val newest = exe("UltiMaker Cura 5.8.1/UltiMaker-Cura.exe")
        val slicers = DesktopSlicers(system = "Linux", path = "")
        assertEquals(newest.absolutePath, slicers.resolved("${root.absolutePath}/UltiMaker Cura */UltiMaker-Cura.exe"))
        assertTrue(slicers.found("\"${root.absolutePath}/UltiMaker Cura */UltiMaker-Cura.exe\" \"\$file\"") == true)
        assertFalse(slicers.found("\"${root.absolutePath}/Bambu Studio/bambu-studio.exe\"") == true, "not installed")
    }

    @Test
    fun aBareNameIsLookedForOnTheSearchPathAndAnAddressCannotBeTold() {
        val prusa = exe("bin/prusa-slicer")
        val slicers = DesktopSlicers(system = "Linux", path = prusa.parent)
        assertEquals(prusa.absolutePath, slicers.resolved("prusa-slicer"))
        assertNull(slicers.found("bambustudio://open?file=\$uri"))
    }

    @Test
    fun windowsListsTheFourSlicersAtTheirInstalledPlaces() {
        val names = DesktopSlicers(system = "Windows 11").builtIns.map { it.name }
        assertEquals(listOf("Bambu Studio", "OrcaSlicer", "PrusaSlicer", "UltiMaker Cura"), names)
    }
}
