package dittocad.desktop

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slicers are found on any drive from what their installers registered, as on the owner's PC (2026-12-13): Bambu Studio,
 * PrusaSlicer and two versions of Cura on E:, none at the C:\Program Files guesses listed before.
 */
class WindowsSlicersTest {
    /** A registry of [values] by key, each key's subkeys the keys one level under it. */
    private class Keys(val values: Map<String, Map<String, String>>) : WindowsSlicers.Registry {
        override fun subkeys(key: String) = values.keys.filter { it.startsWith("$key\\") }
            .map { it.removePrefix("$key\\").substringBefore('\\') }.distinct()

        override fun valueNames(key: String) = values[key]?.keys?.toList().orEmpty()

        override fun value(key: String, name: String) = values[key]?.get(name)
    }

    private val uninstall = "HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall"
    private val uninstall32 = "HKLM\\SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall"
    private val bambu = "E:\\Program Files\\Bambu Studio\\bambu-studio.exe"
    private val prusa = "E:\\Program Files\\Prusa3D\\PrusaSlicer\\prusa-slicer.exe"
    private val cura42 = "E:\\Program Files\\Ultimaker Cura 4.2\\Cura.exe"
    private val cura48 = "E:\\Program Files\\Ultimaker Cura 4.8.0\\Cura.exe"

    private fun found(keys: Map<String, Map<String, String>>, there: Set<String>) =
        WindowsSlicers(Keys(keys)) { it in there }.found().associate { it.name to it.launch }

    @Test
    fun theProgramsListFindsEachOnItsOwnDriveTheNewestOfSeveralVersions() {
        val keys = mapOf(
            "$uninstall\\Bambu Studio" to mapOf("DisplayName" to "Bambu Studio", "DisplayIcon" to bambu),
            "$uninstall\\PrusaSlicer_is1" to mapOf(
                "DisplayName" to "PrusaSlicer",
                "InstallLocation" to "E:\\Program Files\\Prusa3D\\PrusaSlicer\\",
                "DisplayIcon" to prusa,
            ),
            "$uninstall32\\Ultimaker Cura 4.2" to mapOf(
                "DisplayName" to "Ultimaker Cura 4.2",
                "DisplayIcon" to "E:\\Program Files\\Ultimaker Cura 4.2\\Cura.ico",
            ),
            "$uninstall32\\Ultimaker Cura 4.8.0" to mapOf(
                "DisplayName" to "Ultimaker Cura 4.8.0",
                "DisplayIcon" to "E:\\Program Files\\Ultimaker Cura 4.8.0\\Cura.ico",
            ),
            "$uninstall\\Notepad++" to mapOf("DisplayName" to "Notepad++", "DisplayIcon" to "C:\\npp\\notepad++.exe"),
        )
        assertEquals(
            mapOf(
                "Bambu Studio" to "\"$bambu\" \"\$file\"",
                "PrusaSlicer" to "\"$prusa\" \"\$file\"",
                "UltiMaker Cura" to "\"$cura48\" \"\$file\"",
            ),
            found(keys, setOf(bambu, prusa, cura42, cura48)),
        )
    }

    @Test
    fun anAddressSchemesCommandFindsTheSlicerItRunsEvenThroughAHelper() {
        val keys = mapOf(
            "HKLM\\SOFTWARE\\Classes\\bambustudio\\shell\\open\\command" to mapOf("" to "\"$bambu\"  \"%1\""),
            // PrusaSlicer's scheme, claimed by a helper that opens Bambu Studio: it finds Bambu Studio, not PrusaSlicer.
            "HKCU\\SOFTWARE\\Classes\\prusaslicer\\shell\\open\\command" to
                mapOf("" to "\"E:\\Program Files\\UrlProtocolFileOpener.exe\" \"$bambu\" \"%1\""),
        )
        assertEquals(mapOf("Bambu Studio" to "\"$bambu\" \"\$file\""), found(keys, setOf(bambu, prusa)))
    }

    @Test
    fun theProgramsThatOpenMeshFilesAndAppPathsFindSlicersTheListMisses() {
        val orca = "D:\\Tools\\OrcaSlicer\\orca-slicer.exe"
        val keys = mapOf(
            "HKCU\\SOFTWARE\\Classes\\.3mf\\OpenWithProgids" to mapOf(" Bambu.Studio.1" to ""),
            "HKCU\\SOFTWARE\\Classes\\ Bambu.Studio.1\\shell\\open\\command" to mapOf("" to "\"$bambu\"  \"%1\""),
            "HKCU\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Explorer\\FileExts\\.stl\\OpenWithList" to
                mapOf("a" to "prusa-slicer.exe", "MRUList" to "a"),
            "HKLM\\SOFTWARE\\Classes\\Applications\\prusa-slicer.exe\\shell\\open\\command" to mapOf("" to "$prusa %1"),
            "HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\App Paths\\orca-slicer.exe" to mapOf("" to orca),
        )
        assertEquals(
            listOf("Bambu Studio", "OrcaSlicer", "PrusaSlicer"),
            found(keys, setOf(bambu, prusa, orca)).keys.toList(),
            "in the list's order",
        )
    }

    @Test
    fun aRegisteredProgramNoLongerThereIsNotListed() {
        val keys = mapOf("$uninstall\\Bambu Studio" to mapOf("DisplayName" to "Bambu Studio", "DisplayIcon" to bambu))
        assertEquals(emptyMap(), found(keys, emptySet()))
    }
}
