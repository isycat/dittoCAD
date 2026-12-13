package dittocad.desktop

import dittocad.ui.Slicer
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
        val slicers = DesktopSlicers(system = "Linux", path = "", installed = { emptyList() })
        assertEquals(newest.absolutePath, slicers.resolved("${root.absolutePath}/UltiMaker Cura */UltiMaker-Cura.exe"))
        assertTrue(slicers.found("\"${root.absolutePath}/UltiMaker Cura */UltiMaker-Cura.exe\" \"\$file\"") == true)
        assertFalse(slicers.found("\"${root.absolutePath}/Bambu Studio/bambu-studio.exe\"") == true, "not installed")
    }

    @Test
    fun aBareNameIsLookedForOnTheSearchPathAndAnAddressCannotBeTold() {
        val prusa = exe("bin/prusa-slicer")
        val slicers = DesktopSlicers(system = "Linux", path = prusa.parent, installed = { emptyList() })
        assertEquals(prusa.absolutePath, slicers.resolved("prusa-slicer"))
        assertNull(slicers.found("bambustudio://open?file=\$uri"))
    }

    @Test
    fun windowsListsTheSlicersFoundInstalledLookedForAgainOnAsking() {
        var looks = 0
        val slicers = DesktopSlicers(system = "Windows 11", installed = { listOf(Slicer("Bambu Studio", "look ${++looks}")) })
        assertEquals(listOf("look 1"), slicers.builtIns.map { it.launch }, "the look begun at the start")
        assertEquals(listOf("look 2"), slicers.builtIns.map { it.launch }, "looked for again")
    }

    @Test
    fun aMacApplicationNamedByItsPathIsFoundOnlyWhereItIs() {
        val app = File(root, "Applications/BambuStudio.app").apply { mkdirs() }
        val slicers = DesktopSlicers(system = "Mac OS X", installed = { emptyList() })
        assertTrue(slicers.found("open -a \"${app.absolutePath}\" \"\$file\"") == true)
        assertFalse(slicers.found("open -a \"${root.absolutePath}/Applications/Gone.app\" \"\$file\"") == true)
        assertNull(slicers.found("open -a \"BambuStudio\" \"\$file\""), "named alone, only opening it tells")
    }
}
