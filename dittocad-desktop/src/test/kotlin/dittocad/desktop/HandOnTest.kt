package dittocad.desktop

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A steady drag turns the view by even steps: each frame drawn takes all the pointer went since the frame before, so
 * what a frame moves the view by follows how long the frame took, to within one of the mouse's own reports. A timer of
 * its own at the screen's rate, not in step with the frames, beat against them: one frame took two of its hand-ons and
 * the next none (owner, 2026-11-26).
 */
class HandOnTest {
    @Test
    fun aSteadyDragMovesEachFrameByWhatThePointerWentSinceTheLast() {
        val pace = HandOn(FRAME)
        // A mouse reporting every millisecond, a pixel each; frames drawn about every 16.7 ms, some a few ms late.
        var nextReport = 0L
        var pointer = 0L
        var handedTo = 0L
        val steps = ArrayList<Pair<Long, Long>>()
        var lastFrame = 0L
        var frameAt = FRAME
        var frames = 0
        while (frames < FRAMES) {
            if (nextReport < frameAt) {
                pointer++
                if (pace.kept(nextReport, nextReport) == HandOn.At.NOW) {
                    handedTo = pointer
                    pace.handed(nextReport)
                }
                nextReport += REPORT
            } else {
                val before = handedTo
                pace.drawn()
                if (pace.frame()) {
                    handedTo = pointer
                    pace.handed(frameAt)
                }
                steps += (handedTo - before) to (frameAt - lastFrame)
                lastFrame = frameAt
                frames++
                frameAt += FRAME + (frames % 5) * JITTER
            }
        }
        // Past the first frame, which the move after rest went ahead of: each frame's step is its own time's travel.
        steps.drop(1).forEach { (moved, took) ->
            val expected = took / REPORT
            assertTrue(abs(moved - expected) <= 1, "a frame of ${took / 1000} µs moved the view $moved pixels, not $expected")
        }
    }

    @Test
    fun aMouseAtAnyRateIsHandedOnAtMostOnceAFrame() {
        val pace = HandOn(FRAME)
        var handed = 0
        var now = 0L
        val until = FRAME * FRAMES
        var frameAt = FRAME
        while (now < until) {
            if (pace.kept(now, now) == HandOn.At.NOW) handed++.also { pace.handed(now) }
            now += FAST_REPORT
            if (now >= frameAt) {
                pace.drawn()
                if (pace.frame()) handed++.also { pace.handed(frameAt) }
                frameAt += FRAME
            }
        }
        assertTrue(handed <= FRAMES + 1, "$handed hand-ons in $FRAMES frames of a 4000 Hz mouse")
    }

    /**
     * The events' own clock counts whole ticks of the system's, about 16 ms on Windows: a steady drag whose stamps jump a
     * tick between two events has not rested, and its move goes with the next frame drawn, not between frames (the exe's
     * window check, 2026-12-09: 899 hand-ons against a limit of 724).
     */
    @Test
    fun aClockTickInASteadyDragIsNoRest() {
        val pace = HandOn(SCREEN)
        var handed = 0
        var frames = 0
        var now = 0L
        var frameAt = SLOW_FRAME
        while (now < FLOOD) {
            if (pace.kept(now, now - now % TICK) == HandOn.At.NOW) handed++.also { pace.handed(now) }
            now += FLOOD_REPORT
            if (now >= frameAt) {
                frames++
                pace.drawn()
                if (pace.frame()) handed++.also { pace.handed(frameAt) }
                frameAt += SLOW_FRAME
            }
        }
        assertTrue(handed <= frames + 1, "$handed hand-ons in $frames frames drawn")
    }

    /**
     * The window's thread behind a flood of events (smoke-model's portable check, 2026-11-30: 794 hand-ons in 359 frames
     * drawn): what is kept goes with the frames the window draws, never between them as its thread comes free, nor again
     * from the timer kept for a window that draws none.
     */
    @Test
    fun aFloodedWindowHandsOnOnlyWithTheFramesItDraws() {
        val window = FloodedWindow(HandOn(SCREEN))
        window.run()
        assertTrue(window.handed <= window.frames + 1, "${window.handed} hand-ons in ${window.frames} frames drawn")
    }

    /**
     * One window thread taking its queue in order: events made every [FLOOD_REPORT] for [FLOOD], each costing it
     * [EVENT]; a frame at each of the screen's, drawn when something waits for one; what a frame hands on posted behind
     * it; and the late timer's tasks.
     */
    private class FloodedWindow(private val pace: HandOn) {
        private val queue = ArrayDeque<Item>()
        private val timers = ArrayList<Long>()
        private var now = 0L
        private var nextEvent = 0L
        private var nextFrame = SCREEN
        private var waitingForFrame = false
        var frames = 0
        var handed = 0

        fun run() {
            while (arrive()) take(queue.removeFirst())
        }

        /** What came while the thread was busy joins its queue in the order it came; false once nothing more will. */
        private fun arrive(): Boolean {
            while (true) {
                val due = listOfNotNull(nextEvent.takeIf { it < FLOOD }, nextFrame, timers.minOrNull()).min()
                val nothingMore = nextEvent >= FLOOD && timers.isEmpty()
                if (due > now && (queue.isNotEmpty() || nothingMore)) return queue.isNotEmpty()
                now = maxOf(now, due)
                when (due) {
                    nextEvent -> queue.addLast(Item.Event(nextEvent)).also { nextEvent += FLOOD_REPORT }
                    nextFrame -> queue.addLast(Item.Frame).also { nextFrame += SCREEN }
                    else -> queue.addLast(Item.Late).also { timers.remove(due) }
                }
            }
        }

        private fun take(item: Item) {
            when (item) {
                is Item.Event -> kept(item.came)
                Item.Frame -> if (waitingForFrame) {
                    now += RENDER
                    frames++
                    waitingForFrame = false
                    pace.drawn()
                    queue.addLast(Item.Handing)
                }
                Item.Handing -> if (pace.frame()) hand()
                Item.Late -> if (pace.late(now)) hand()
            }
        }

        private fun kept(came: Long) {
            now += EVENT
            when (pace.kept(now, came)) {
                HandOn.At.NOW -> hand()
                HandOn.At.FRAME -> {
                    waitingForFrame = true
                    timers += now + 2 * SCREEN
                }
                HandOn.At.WAITING -> Unit
            }
        }

        private fun hand() {
            handed++
            pace.handed(now)
            now += DISPATCH
        }
    }

    private sealed interface Item {
        class Event(val came: Long) : Item

        object Frame : Item

        object Handing : Item

        object Late : Item
    }

    private companion object {
        const val FRAME = 16_666_667L
        const val REPORT = 1_000_000L
        const val FAST_REPORT = 250_000L
        const val JITTER = 1_500_000L
        const val FRAMES = 120

        // A 240 Hz screen; a mouse at 40000 Hz whose events cost the thread more than they come apart, for a second.
        const val SCREEN = 4_166_667L
        const val FLOOD_REPORT = 25_000L
        const val EVENT = 30_000L
        const val RENDER = 2_000_000L
        const val DISPATCH = 3_000_000L
        const val FLOOD = 1_000_000_000L

        // The system clock's tick on Windows; a window drawing slower than its screen, 100 frames a second.
        const val TICK = 15_625_000L
        const val SLOW_FRAME = 10_000_000L
    }
}
