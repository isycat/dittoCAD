package dittocad.ui

import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Duration
import java.time.Instant
import kotlin.io.path.deleteIfExists
import kotlin.io.path.fileSize
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.useLines
import kotlin.io.path.writeText

/**
 * How much the reports of failures the app filed itself may hold: the documents of the newest, up to [bytes] in all and
 * [age] old, the last [always] whatever they hold. An older one loses its documents and history, which are nearly all of
 * its size, and says so; its text, screenshot and errors stay. Only a report marked [ReportFolders.BY_ITSELF] is ever
 * touched, so one a person filed never is, nor one from before the mark.
 */
class OwnReportLimit(
    private val bytes: Long = MOST_BYTES,
    private val age: Duration = MOST_AGE,
    private val always: Int = NEWEST,
    private val now: () -> Instant = Instant::now,
) {
    /** Brings the reports in [root] within the limit. */
    fun keep(root: Path) {
        val filed = root.listDirectoryEntries().filter { it.isDirectory() }
            .mapNotNull { place -> ReportFolders.NUMBERED.matchEntire(place.name)?.groupValues?.get(1)?.toIntOrNull()?.let { it to place } }
            .sortedByDescending { it.first }.map { it.second }
            .filter { place -> HEAVY.any { place.resolve(it).isRegularFile() } && byItself(place) }
        // Files of one size are taken for one file, as the same document in several reports is stored once.
        val counted = HashSet<Long>()
        var held = 0L
        var full = false
        val oldest = now() - age
        filed.forEachIndexed { index, place ->
            held += HEAVY.map(place::resolve).filter { it.isRegularFile() }.map { it.fileSize() }.filter(counted::add).sum()
            full = full || held > bytes
            val old = place.resolve(ReportFolders.REPORT).getLastModifiedTime().toInstant() < oldest
            if (index >= always && (full || old)) lighten(place)
        }
    }

    private fun byItself(place: Path): Boolean {
        val report = place.resolve(ReportFolders.REPORT)
        // Only the list at the top is the app's own; what follows is what went wrong, in anyone's words.
        return report.isRegularFile() && report.useLines { lines ->
            lines.takeWhile { !it.startsWith("## ") }.any { it == "- ${ReportFolders.BY_ITSELF}" }
        }
    }

    /** Takes [place]'s documents away; one a program holds open stays until the next report. */
    private fun lighten(place: Path) {
        val gone = HEAVY.filter { name -> runCatching { place.resolve(name).deleteIfExists() }.getOrDefault(false) }
        if (gone.isEmpty()) return
        runCatching {
            place.resolve(ReportFolders.REPORT)
                .writeText("\nRemoved to save space: ${gone.joinToString(", ")}\n", options = arrayOf(StandardOpenOption.APPEND))
        }
    }

    private companion object {
        const val MOST_BYTES = 500L * 1024 * 1024
        const val NEWEST = 5
        val MOST_AGE: Duration = Duration.ofDays(60)
        val HEAVY = listOf(ReportFolders.DOCUMENT, ReportFolders.BEFORE, ReportFolders.HISTORY)
            .flatMap { listOf(it, it + ReportFolders.PACKED) }
    }
}
