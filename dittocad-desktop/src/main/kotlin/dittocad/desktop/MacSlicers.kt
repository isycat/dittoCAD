package dittocad.desktop

import dittocad.ui.Slicer
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The slicers installed on a Mac: the applications in [folders] (`/Applications` and the user's own, and a folder of
 * them one level down, as some installers make), and any other the system's own index lists ([indexed], Spotlight's
 * list of applications), wherever it is. An application is told for which slicer it is by its name, a version after it
 * allowed; the newest kept where there are several. Each is started by `open -a` with its application's path and the file.
 */
class MacSlicers(
    private val folders: List<File> = listOf(File("/Applications"), File(System.getProperty("user.home"), "Applications")),
    private val indexed: () -> List<String> = ::spotlightApplications,
) : SlicerFinder {
    override fun found(): List<Slicer> {
        val applications = (folders.flatMap(::applicationsIn) + indexed().map(::File).filter { it.isDirectory })
            .map { it.absolutePath }.distinct()
        return KNOWN_SLICERS.mapNotNull { known ->
            applications.filter { known.named(File(it).name.removeSuffix(".app")) }.maxWithOrNull(NEWEST)
                ?.let { Slicer(known.name, "open -a \"$it\" \"\$file\"") }
        }
    }

    private fun applicationsIn(folder: File): List<File> = folder.listFiles().orEmpty().flatMap { entry ->
        when {
            entry.name.endsWith(".app") && entry.isDirectory -> listOf(entry)
            entry.isDirectory -> entry.listFiles().orEmpty().filter { it.name.endsWith(".app") && it.isDirectory }
            else -> emptyList()
        }
    }
}

/** Every application Spotlight knows of, by its path; none where Spotlight cannot be asked. */
private fun spotlightApplications(): List<String> = runCatching {
    val asked = ProcessBuilder("mdfind", "kMDItemContentType == 'com.apple.application-bundle'")
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    val lines = asked.inputStream.bufferedReader().readLines()
    // Read to its end, it has answered; one that hangs is not waited on past this.
    if (!asked.waitFor(SPOTLIGHT_SECONDS, TimeUnit.SECONDS)) asked.destroy()
    lines.filter { it.isNotBlank() }
}.getOrDefault(emptyList())

private const val SPOTLIGHT_SECONDS = 10L
