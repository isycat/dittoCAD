package dittocad.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** On a Mac, slicers are the applications in the applications folders or anywhere Spotlight lists one, opened by path. */
class MacSlicersTest {
    private val root = Files.createTempDirectory("mac-slicers").toFile()

    private fun app(path: String) = File(root, path).apply { mkdirs() }

    @Test
    fun applicationsAreFoundInTheFoldersOneLevelDownAndWhereSpotlightListsThem() {
        val bambu = app("Applications/BambuStudio.app")
        app("Applications/UltiMaker Cura 5.7.0.app")
        val cura = app("Applications/UltiMaker Cura 5.8.1.app")
        val prusa = app("Applications/Prusa3D/PrusaSlicer.app")
        val orca = app("Elsewhere/OrcaSlicer.app")
        app("Applications/Safari.app")
        val found = MacSlicers(listOf(File(root, "Applications")), indexed = { listOf(orca.absolutePath, "/gone/X.app") })
            .found().associate { it.name to it.launch }
        assertEquals(
            mapOf(
                "Bambu Studio" to "open -a \"${bambu.absolutePath}\" \"\$file\"",
                "OrcaSlicer" to "open -a \"${orca.absolutePath}\" \"\$file\"",
                "PrusaSlicer" to "open -a \"${prusa.absolutePath}\" \"\$file\"",
                "UltiMaker Cura" to "open -a \"${cura.absolutePath}\" \"\$file\"",
            ),
            found,
        )
    }

    @Test
    fun noApplicationsNoSlicers() {
        assertEquals(emptyList(), MacSlicers(listOf(File(root, "none")), indexed = { emptyList() }).found())
    }
}
