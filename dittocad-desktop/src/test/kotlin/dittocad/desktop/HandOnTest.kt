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
                if (pace.kept(nextReport) == HandOn.At.NOW) {
                    handedTo = pointer
                    pace.handed(nextReport)
                }
                nextReport += REPORT
            } else {
                val before = handedTo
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
            if (pace.kept(now) == HandOn.At.NOW) handed++.also { pace.handed(now) }
            now += FAST_REPORT
            if (now >= frameAt) {
                if (pace.frame()) handed++.also { pace.handed(frameAt) }
                frameAt += FRAME
            }
        }
        assertTrue(handed <= FRAMES + 1, "$handed hand-ons in $FRAMES frames of a 4000 Hz mouse")
    }

    private companion object {
        const val FRAME = 16_666_667L
        const val REPORT = 1_000_000L
        const val FAST_REPORT = 250_000L
        const val JITTER = 1_500_000L
        const val FRAMES = 120
    }
}
