package dittocad.desktop

import kotlin.math.abs
import kotlin.random.Random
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
                    pace.spent()
                }
                nextReport += REPORT
            } else {
                val before = handedTo
                pace.drawn(frameAt)
                if (pace.frame()) {
                    handedTo = pointer
                    pace.spent()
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
            if (pace.kept(now, now) == HandOn.At.NOW) handed++.also { pace.spent() }
            now += FAST_REPORT
            if (now >= frameAt) {
                pace.drawn(frameAt)
                if (pace.frame()) handed++.also { pace.spent() }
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
            if (pace.kept(now, now - now % TICK) == HandOn.At.NOW) handed++.also { pace.spent() }
            now += FLOOD_REPORT
            if (now >= frameAt) {
                frames++
                pace.drawn(frameAt)
                if (pace.frame()) handed++.also { pace.spent() }
                frameAt += SLOW_FRAME
            }
        }
        assertTrue(handed <= frames + 1, "$handed hand-ons in $frames frames drawn")
    }

    /**
     * The window's thread behind a flood of events (smoke-model's portable check, 2026-11-30: 794 hand-ons in 359 frames
     * drawn): what is kept goes with the frames the window draws, never between them as its thread comes free.
     */
    @Test
    fun aFloodedWindowHandsOnOnlyWithTheFramesItDraws() {
        val window = FloodedWindow(HandOn(SCREEN))
        window.run()
        assertTrue(window.handed <= window.frames + 1, "${window.handed} hand-ons in ${window.frames} frames drawn")
    }

    /**
     * A window drawing far slower than its screen, as one off every screen or behind a flood of events draws, while a
     * fast mouse moves: what is kept goes with its frames alone (smoke-model's window check, 205 hand-ons in 119 frames, 2026-12-10).
     */
    @Test
    fun aWindowDrawingSlowerThanItsScreenHandsOnOnlyWithItsFrames() {
        val pace = HandOn(SCREEN)
        // The window has drawn at its own pace before the mouse moves, as the check's has since it opened.
        (WARM_FRAMES downTo 1).forEach { pace.drawn(-it * WINDOW_FRAME) }
        var handed = 0
        var frames = 0
        var now = 0L
        var frameAt = WINDOW_FRAME
        while (now < FLOOD) {
            when (pace.kept(now, now)) {
                HandOn.At.NOW -> handed++.also { pace.spent() }
                HandOn.At.FRAME, HandOn.At.WAITING -> Unit
            }
            now += FLOOD_REPORT
            if (now >= frameAt) {
                frames++
                pace.drawn(frameAt)
                if (pace.frame()) handed++.also { pace.spent() }
                frameAt += WINDOW_FRAME + (frames % 3) * JITTER
            }
        }
        assertTrue(handed <= frames + 1, "$handed hand-ons in $frames frames drawn")
    }

    /**
     * The same window's thread now and then busy for a few ms between two events of the flood, their stamps on a clock
     * that ticks every 16 ms: a gap of a few ms is no rest, and nothing goes between its frames (smoke-model's window
     * check, 67 hand-ons at once in 81 frames, 2026-12-10).
     */
    @Test
    fun aBusyThreadBetweenTwoEventsOfAFloodIsNoRest() {
        val pace = HandOn(SCREEN)
        (WARM_FRAMES downTo 1).forEach { pace.drawn(-it * WINDOW_FRAME) }
        var handed = 0
        var frames = 0
        var now = 0L
        var frameAt = WINDOW_FRAME
        while (now < FLOOD) {
            when (pace.kept(now, now - now % TICK)) {
                HandOn.At.NOW -> handed++.also { pace.spent() }
                HandOn.At.FRAME, HandOn.At.WAITING -> Unit
            }
            now += if (now / FLOOD_REPORT % BUSY_EVERY == 0L) BUSY else FLOOD_REPORT
            if (now >= frameAt) {
                frames++
                pace.drawn(frameAt)
                if (pace.frame()) handed++.also { pace.spent() }
                frameAt += WINDOW_FRAME
            }
        }
        assertTrue(handed <= frames + 1, "$handed hand-ons in $frames frames drawn")
    }

    /**
     * A press, which is never held back, takes what is kept with it between two frames; the frame after takes none of
     * its own, and what came after the press goes with the frame after that (Support Wabeco's window check, a press's or
     * a rest's hand-on on top of a frame's, 204 hand-ons in 199 frames, 2026-12-10).
     */
    @Test
    fun aHandOnBeforeAPressIsTheFramesOwn() {
        val pace = HandOn(SCREEN)
        (WARM_FRAMES downTo 1).forEach { pace.drawn(-it * WINDOW_FRAME) }
        var handed = 0
        var frames = 0
        var now = 0L
        var frameAt = WINDOW_FRAME
        var pressAt = PRESS_EVERY / 2
        while (now < FLOOD) {
            when (pace.kept(now, now)) {
                HandOn.At.NOW -> handed++.also { pace.spent() }
                HandOn.At.FRAME, HandOn.At.WAITING -> Unit
            }
            now += FLOOD_REPORT
            if (now >= pressAt) {
                // What is kept goes before the press, as the press itself does.
                if (pace.waiting) handed++.also { pace.spent() }
                pressAt += PRESS_EVERY
            }
            if (now >= frameAt) {
                frames++
                pace.drawn(frameAt)
                if (pace.frame()) handed++.also { pace.spent() }
                frameAt += WINDOW_FRAME
            }
        }
        assertTrue(handed <= frames + 1, "$handed hand-ons in $frames frames drawn")
    }

    /**
     * Every order the window's thread may take things in, on a heavy model's long, uneven frames: moves in bursts with
     * rests between, the frame's hand-on run some ms after the frame as a task of its own, and presses and releases
     * anywhere. Whatever went first, the hand-ons are at most one for each frame drawn, one more, and the presses and
     * releases that sent what was kept ahead of its frame (Support Wabeco's window check, 186 hand-ons in 173 frames
     * drawn for what was kept, 2 of them before a press, 2026-12-10).
     */
    @Test
    fun anyOrderHandsOnAtMostOnceAFrameDrawn() {
        repeat(ORDERS) { seed ->
            val window = AnyOrder(Random(seed), HandOn(SCREEN))
            window.run()
            assertTrue(
                window.handed <= window.frames + 1 + window.forced,
                "order $seed: ${window.handed} hand-ons in ${window.frames} frames drawn, ${window.forced} before a press",
            )
        }
    }

    /** A window's thread taking moves, frames, their hand-ons and presses in the order [random] gives. */
    private class AnyOrder(private val random: Random, private val pace: HandOn) {
        var handed = 0
        var forced = 0
        var frames = 0
        private var now = 0L
        private var asked = false
        private var frameAt = Long.MAX_VALUE
        private var handAt = Long.MAX_VALUE

        fun run() {
            while (now < FLOOD) {
                now += if (random.nextInt(BURST) == 0) random.nextLong(SCREEN, 4 * WINDOW_FRAME) else FLOOD_REPORT
                if (now >= frameAt) drawn()
                if (now >= handAt) handFrame()
                if (random.nextInt(PRESS_ODDS) == 0 && pace.waiting) hand().also { forced++ }
                when (pace.kept(now, now - now % TICK)) {
                    HandOn.At.NOW -> hand()
                    HandOn.At.FRAME -> ask()
                    HandOn.At.WAITING -> Unit
                }
            }
        }

        private fun drawn() {
            frames++
            asked = false
            frameAt = Long.MAX_VALUE
            pace.drawn(now)
            handAt = now + random.nextLong(0, HAND_GAP)
        }

        private fun handFrame() {
            handAt = Long.MAX_VALUE
            if (pace.frame()) {
                hand()
            } else if (pace.waiting || !pace.given) {
                ask()
            }
        }

        // Every hand-on asks for a frame, which gives it back.
        private fun hand() {
            handed++
            pace.spent()
            ask()
        }

        private fun ask() {
            if (!asked) frameAt = now + HEAVY_FRAMES[random.nextInt(HEAVY_FRAMES.size)]
            asked = true
        }
    }

    /**
     * One window thread taking its queue in order: events made every [FLOOD_REPORT] for [FLOOD], each costing it
     * [EVENT]; a frame at each of the screen's, drawn when something waits for one; what a frame hands on posted behind
     * it.
     */
    private class FloodedWindow(private val pace: HandOn) {
        private val queue = ArrayDeque<Item>()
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
                val due = listOfNotNull(nextEvent.takeIf { it < FLOOD }, nextFrame).min()
                val nothingMore = nextEvent >= FLOOD
                if (due > now && (queue.isNotEmpty() || nothingMore)) return queue.isNotEmpty()
                now = maxOf(now, due)
                when (due) {
                    nextEvent -> queue.addLast(Item.Event(nextEvent)).also { nextEvent += FLOOD_REPORT }
                    else -> queue.addLast(Item.Frame).also { nextFrame += SCREEN }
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
                    pace.drawn(now)
                    queue.addLast(Item.Handing)
                }
                Item.Handing -> if (pace.frame()) {
                    hand()
                } else if (pace.waiting) {
                    waitingForFrame = true
                }
            }
        }

        private fun kept(came: Long) {
            now += EVENT
            when (pace.kept(now, came)) {
                HandOn.At.NOW -> hand().also { waitingForFrame = true }
                HandOn.At.FRAME -> waitingForFrame = true
                HandOn.At.WAITING -> Unit
            }
        }

        private fun hand() {
            handed++
            pace.spent()
            now += DISPATCH
        }
    }

    private sealed interface Item {
        class Event(val came: Long) : Item

        object Frame : Item

        object Handing : Item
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

        // A window drawing about 34 frames a second on that 240 Hz screen.
        const val WINDOW_FRAME = 29_000_000L
        const val WARM_FRAMES = 10L

        // The thread busy 6 ms between two events, every 400 of them.
        const val BUSY = 6_000_000L
        const val BUSY_EVERY = 400L

        // A press, and so a hand-on before it, every 100 ms.
        const val PRESS_EVERY = 100_000_000L

        // A heavy model's frames, long and uneven, in ns; and the frame's hand-on run 3 ms after it, as a task of its own.
        val HEAVY_FRAMES = longArrayOf(16_000_000, 40_000_000, 120_000_000, 25_000_000, 180_000_000, 60_000_000, 90_000_000, 30_000_000)
        const val HAND_GAP = 3_000_000L

        // 500 orders; a rest every 2000 events or so; a press or release every 20000.
        const val ORDERS = 500
        const val BURST = 2_000
        const val PRESS_ODDS = 20_000

        // The system clock's tick on Windows; a window drawing slower than its screen, 100 frames a second.
        const val TICK = 15_625_000L
        const val SLOW_FRAME = 10_000_000L
    }
}
