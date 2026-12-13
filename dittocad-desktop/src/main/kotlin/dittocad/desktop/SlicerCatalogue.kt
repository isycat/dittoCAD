package dittocad.desktop

import dittocad.ui.Slicer

/** What finds the slicers installed on one kind of system, each as it is started there for a file. */
fun interface SlicerFinder {
    /** The slicers found installed, in [KNOWN_SLICERS]' order, at most one of each. */
    fun found(): List<Slicer>
}

/** The finder for [system], as `os.name` names it: Windows' registry, macOS's applications, or else Linux's. */
fun slicerFinder(system: String): SlicerFinder = when {
    system.startsWith("Windows") -> WindowsSlicers()
    system.startsWith("Mac") -> MacSlicers()
    else -> LinuxSlicers()
}

/**
 * A slicer the computer is searched for: its [name] in dittoCAD; its name as an installer lists it ([listed]: Windows'
 * programs list, a Linux `.desktop` entry's Name); its [keys], its names with no spaces, marks or case, as an
 * application, a command, a Flatpak id's last part or an AppImage starts; and its [windows] programs' file names.
 */
class KnownSlicer(val name: String, val listed: Regex, val keys: List<String>, val windows: List<String>) {
    /** Whether [file], an application, command or Flatpak id's last part, is this slicer's, a version after it allowed. */
    fun named(file: String): Boolean = slicerKey(file.replace(VERSION, "")) in keys

    /** Whether [file], an AppImage's name, starts as this slicer's: an AppImage's name carries its version and system. */
    fun startsAs(file: String): Boolean = slicerKey(file).let { key -> keys.any { key.startsWith(it) } }

    private companion object {
        // A version at the end of a name, as in "UltiMaker Cura 5.8.1" or "OrcaSlicer_v2.1".
        val VERSION = Regex("""[\s_-]*[vV]?\d[\d.]*$""")
    }
}

/** [text] lowercased, only its letters and digits kept: "UltiMaker-Cura" and "Ultimaker Cura" are both "ultimakercura". */
fun slicerKey(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

/** The slicers looked for, in the order they are listed. */
val KNOWN_SLICERS = listOf(
    known("Bambu Studio", "^Bambu ?Studio", listOf("bambustudio"), "bambu-studio.exe"),
    known("OrcaSlicer", "^Orca ?Slicer", listOf("orcaslicer"), "orca-slicer.exe"),
    known("PrusaSlicer", "^PrusaSlicer", listOf("prusaslicer"), "prusa-slicer.exe"),
    known("SuperSlicer", "^SuperSlicer", listOf("superslicer"), "superslicer.exe"),
    known("UltiMaker Cura", "^Ultimaker Cura", listOf("ultimakercura", "cura"), "UltiMaker-Cura.exe", "Cura.exe"),
    known("Creality Print", "^Creality ?Print", listOf("crealityprint"), "CrealityPrint.exe", "Creality Print.exe"),
    known("ElegooSlicer", "^Elegoo ?Slicer", listOf("elegooslicer"), "elegoo-slicer.exe", "ElegooSlicer.exe"),
    known("Anycubic Slicer Next", "^Anycubic ?Slicer", listOf("anycubicslicernext", "anycubicslicer"), "AnycubicSlicerNext.exe"),
    known("QIDI Studio", "^QIDI ?Studio", listOf("qidistudio"), "qidi-studio.exe", "QIDIStudio.exe"),
    known("ideaMaker", "^ideaMaker", listOf("ideamaker"), "ideaMaker.exe"),
)

private fun known(name: String, listed: String, keys: List<String>, vararg windows: String) =
    KnownSlicer(name, Regex(listed, RegexOption.IGNORE_CASE), keys, windows.toList())

/** Paths in natural order, numbers by value, so `Cura 4.8.0` comes after `Cura 4.2`: the newest last. */
val NEWEST = Comparator<String> { a, b ->
    val parts = { s: String -> Regex("""\d+|\D+""").findAll(s.lowercase()).map { it.value }.toList() }
    val x = parts(a)
    val y = parts(b)
    x.zip(y).firstNotNullOfOrNull { (p, q) ->
        val c = if (p[0].isDigit() && q[0].isDigit()) p.toBigInteger().compareTo(q.toBigInteger()) else p.compareTo(q)
        c.takeIf { it != 0 }
    } ?: x.size.compareTo(y.size)
}
