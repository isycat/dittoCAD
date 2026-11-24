package dittocad.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A 60 Hz screen's refresh, in nanoseconds. */
private const val REFRESH = 16_666_667L

/**
 * How evenly the model's frames reached the screen, told from when each was presented and when the window gave what it
 * shows: the refreshes missed, and whether the window's thread or the frames' was late for each.
 */
class PresentTimesTest {
    @Test
    fun framesOnEveryRefreshMissNone() {
        val times = PresentTimes()
        repeat(120) { times.record(it * REFRESH + 3_000_000, it * REFRESH, it * REFRESH + 1_000_000) }
        val pace = times.since(0, REFRESH)
        assertEquals(120, pace.frames)
        assertEquals(0, pace.misses.missed)
        assertEquals(REFRESH, pace.waits.middle)
        assertEquals(3_000_000L, pace.latency.middle)
        assertEquals(2_000_000L, pace.making.middle, "made on the frames' thread in the 2 ms after it was begun")
    }

    @Test
    fun aLateFrameMissesRefreshesAndSaysWhetherTheWindowWasLateToo() {
        val times = PresentTimes()
        val presented = (0 until 10).map { it * REFRESH }.toMutableList()
        val given = presented.map { it - 1_000_000 }.toMutableList()
        // The frames' thread late: the window gave the state on time, it came three refreshes after the one before.
        presented[4] = presented[3] + 3 * REFRESH
        for (i in 5 until 10) presented[i] = presented[4] + (i - 4) * REFRESH
        // The window late: it gave its state two refreshes after the one before, and the frame came as late.
        given[8] = given[7] + 2 * REFRESH
        presented[8] = presented[7] + 2 * REFRESH
        presented[9] = presented[8] + REFRESH
        presented.indices.forEach { times.record(presented[it], given[it]) }
        val pace = times.since(0, REFRESH)
        assertEquals(3, pace.misses.missed, "two refreshes missed by the frames' thread and one by the window")
        assertEquals(1, pace.misses.windowMissed)
        assertEquals(3 * REFRESH, pace.waits.worst)
    }

    @Test
    fun aPhaseCountsOnlyItsOwnFramesAndSaysWhereOlderOnesWereDropped() {
        val times = PresentTimes(capacity = 8)
        repeat(4) { times.record(it * REFRESH, it * REFRESH) }
        assertEquals(2, times.since(2 * REFRESH, REFRESH).frames)
        assertFalse(times.since(0, REFRESH).dropped)
        repeat(20) { times.record((4 + it) * REFRESH, (4 + it) * REFRESH) }
        val all = times.since(0, REFRESH)
        assertEquals(8, all.frames)
        assertTrue(all.dropped, "more frames came than are kept")
    }
}
