package dittocad.desktop

import dittocad.render.PresentTimes
import dittocad.ui.OrbitStartLog
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal const val ORBITS = "orbit-starts.log"
private const val ORBITS_BEFORE = "orbit-starts.previous.log"

/**
 * When each turn or pan of the view by a drag began, how long until its first moved frame reached the screen, and
 * what else was at work then, one line a drag in [ORBITS] beside the error log: so a start that lags in someone's hands
 * says why. Told three times a drag, never for a move of the pointer ([OrbitStartLog]); the line is written a little
 * after the first move, off the window's thread, once the frame has been presented. At most one line every
 * [apartMillis], those between counted on the next; the file is started afresh past [most] bytes, the one before kept.
 *
 * A line: `2026-11-25T21:05:03.123 orbit press>zone 42 ms, zone>moved 1 ms, moved>shown 7.0 ms, behind nothing,
 * gc 0 for 0 ms, 0 not logged`: the time of the press; from the press to leaving the dead zone; from there to the first
 * step that moved the view; from that step to the first frame begun after it reaching the screen ("not shown" where
 * none did in [waitMillis]); what worked behind the window as it moved (evaluating, collisions); the garbage collections
 * from the press to the line, and how long they took; how many drags since the line before went unlogged.
 */
internal class OrbitLog(
    folder: Path,
    private val times: () -> PresentTimes?,
    private val waitMillis: Long = 400L,
    private val apartMillis: Long = 1_000L,
    private val most: Long = MOST_BYTES,
    /** The clock lines are kept apart by, in nanoseconds: the system's, or a test's own. */
    private val clock: () -> Long = System::nanoTime,
) : OrbitStartLog {
    private val file: File = folder.resolve(ORBITS).also { Files.createDirectories(folder) }.toFile()
    private val before: Path = folder.resolve(ORBITS_BEFORE)
    private val writer = Executors.newSingleThreadScheduledExecutor { run ->
        Thread(run, "dittoCAD orbit log").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    // Each on the window's thread: when the press came, with the collections so far, and when the drag left the zone.
    private var pressedAt = 0L
    private var pressedWhen: LocalDateTime? = null
    private var collections = 0L to 0L
    private var leftAt = 0L

    // On the log's thread: when the last line was written, and how many drags went unlogged since.
    private var lastLine = Long.MIN_VALUE / 2
    private var unlogged = 0

    override fun pressed() {
        pressedAt = System.nanoTime()
        pressedWhen = null
        collections = collected()
        leftAt = 0L
    }

    override fun leftDeadZone() {
        leftAt = System.nanoTime()
    }

    override fun moved(orbit: Boolean, behind: String) {
        val movedAt = System.nanoTime()
        val (press, left, gc) = Triple(pressedAt, leftAt.takeIf { it != 0L } ?: movedAt, collections)
        val start = Start(orbit, LocalDateTime.now().minusNanos(movedAt - press), Triple(press, left, movedAt), behind, gc)
        writer.schedule({ line(start) }, waitMillis, TimeUnit.MILLISECONDS)
    }

    /**
     * A drag's start: a turn or a pan, the time of its press, when ([nanos]) it was pressed, left the dead zone and moved
     * the view, what worked behind, and the collections as it was pressed.
     */
    private class Start(
        val orbit: Boolean,
        val at: LocalDateTime,
        val nanos: Triple<Long, Long, Long>,
        val behind: String,
        val gc: Pair<Long, Long>,
    )

    private fun line(start: Start) {
        val (orbit, at, behind) = Triple(start.orbit, start.at, start.behind)
        val (press, left, moved) = start.nanos
        val gc = start.gc
        val now = clock()
        if (now - lastLine < apartMillis * NANOS_IN_MILLI) {
            unlogged++
            return
        }
        lastLine = now
        val shown = times()?.firstBegunSince(moved)
        val (count, millis) = collected().let { (c, m) -> c - gc.first to m - gc.second }
        val text = "${at.truncatedTo(ChronoUnit.MILLIS).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)} ${if (orbit) "orbit" else "pan"} " +
            "press>zone ${(left - press) / NANOS_IN_MILLI} ms, zone>moved ${(moved - left) / NANOS_IN_MILLI} ms, " +
            "moved>shown ${shown?.let { "%.1f ms".format((it - moved) / NANOS_IN_MILLI.toDouble()) } ?: "not shown"}, " +
            "behind $behind, gc $count for $millis ms, $unlogged not logged"
        unlogged = 0
        runCatching {
            if (file.exists() && file.length() > most) Files.move(file.toPath(), before, StandardCopyOption.REPLACE_EXISTING)
            file.appendText(text + System.lineSeparator())
        }
    }

    /**
     * Waits until every line asked for so far has been written or counted as unlogged: a flush queued as long after now
     * as a line waits for its frame, so it runs after every line already asked for.
     */
    internal fun awaitWritten() {
        writer.schedule({}, waitMillis, TimeUnit.MILLISECONDS).get()
    }

    /** How many garbage collections there have been, and how long they took in all, in milliseconds. */
    private fun collected(): Pair<Long, Long> = ManagementFactory.getGarbageCollectorMXBeans()
        .fold(0L to 0L) { (count, time), bean -> count + maxOf(0L, bean.collectionCount) to time + maxOf(0L, bean.collectionTime) }

    private companion object {
        const val NANOS_IN_MILLI = 1_000_000L

        /** How large the log grows before it starts afresh: 256 KB. */
        const val MOST_BYTES = 262_144L
    }
}
