package dittocad.desktop

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The orbit log writes a line a drag in its format, at most one every so often, and starts its file afresh past a size.
 * Waits on the log's own writing, never on a clock.
 */
class OrbitLogTest {
    private fun lines(log: OrbitLog, folder: java.nio.file.Path, drags: Int): List<String> {
        repeat(drags) {
            log.pressed()
            log.leftDeadZone()
            log.moved(orbit = it % 2 == 0, behind = "collisions")
        }
        log.awaitWritten()
        return Files.readAllLines(folder.resolve(ORBITS))
    }

    @Test
    fun aDragIsOneLineSayingHowLongItsStartTookAndWhatWorkedBehind() {
        val folder = Files.createTempDirectory("orbit-log")
        try {
            val written = lines(OrbitLog(folder, { null }, waitMillis = 0, apartMillis = 0), folder, 1)
            assertEquals(1, written.size, "one line: $written")
            val line = written.single()
            val format = Regex(
                """\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)? orbit press>zone \d+ ms, zone>moved \d+ ms, moved>shown not shown, """ +
                    """behind collisions, gc \d+ for \d+ ms, 0 not logged""",
            )
            assertTrue(format.matches(line), line)
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun dragsCloseTogetherAreCountedOnTheNextLineNotEachWritten() {
        val folder = Files.createTempDirectory("orbit-log")
        try {
            // A clock that stands still: every drag comes within the time lines are kept apart by, however slow the machine.
            val log = OrbitLog(folder, { null }, waitMillis = 0, apartMillis = APART, clock = { 0L })
            assertEquals(1, lines(log, folder, DRAGS).size, "one line for $DRAGS drags close together")
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun aFullLogStartsAfreshKeepingTheOneBefore() {
        val folder = Files.createTempDirectory("orbit-log")
        try {
            Files.writeString(folder.resolve(ORBITS), "x".repeat(SMALL.toInt() + 1))
            val written = lines(OrbitLog(folder, { null }, waitMillis = 0, apartMillis = 0, most = SMALL), folder, 1)
            assertEquals(1, written.size, "afresh: $written")
            assertTrue(Files.exists(folder.resolve("orbit-starts.previous.log")), "the one before kept")
        } finally {
            folder.toFile().deleteRecursively()
        }
    }

    private companion object {
        const val DRAGS = 20
        const val SMALL = 100L
        const val APART = 1_000L
    }
}
