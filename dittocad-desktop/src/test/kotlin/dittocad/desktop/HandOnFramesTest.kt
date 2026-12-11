package dittocad.desktop

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.awt.Canvas
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import java.awt.event.MouseWheelEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * A move held for the next frame is handed on as a task of the window's thread of its own, never from inside the
 * coroutine that waits on the frames: dispatched there it re-entered the interface's dispatcher while that ran its
 * tasks, and broke them.
 */
class HandOnFramesTest {
    private var moves = 0
    private val target = Canvas().apply {
        addMouseMotionListener(
            object : MouseMotionAdapter() {
                override fun mouseMoved(event: MouseEvent) {
                    moves++
                }
            },
        )
    }

    private fun move(x: Int) = MouseEvent(target, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0, x, 0, 0, false)

    /** A frame clock that draws one frame whenever asked. */
    private object EachAsked : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = onFrame(System.nanoTime())
    }

    @Test
    fun aMoveHeldForTheFrameIsHandedOnOutsideTheFramesCoroutine() {
        val posted = ArrayDeque<Runnable>()
        val pace = PointerPace(frameNanos = 1_000_000_000L, post = posted::addLast)
        runBlocking(EachAsked) {
            // The first move after a rest goes at once; the next, within the frame, is held for the next frame.
            pace.dispatchEvent(move(1))
            pace.dispatchEvent(move(2))
            assertEquals(1, moves, "the second move is held")
            val frames = launch { pace.handOnFrames() }
            repeat(3) { yield() }
            assertEquals(1, moves, "nothing is handed on from inside the frames' coroutine")
            frames.cancel()
        }
        // The frame's posted task, run as the window's thread runs it, outside the coroutine: the held move goes then.
        while (posted.isNotEmpty()) posted.removeFirst().run()
        assertEquals(2, moves, "the held move is handed on by the posted task")
    }

    /**
     * Nothing kept is ever left behind: a wheel turned while the pointer moves, each sending the other ahead of its frame,
     * and presses between, then a rest; within a few frames everything is handed on, and the move after the rest goes at
     * once.
     */
    @Test
    fun whatIsKeptIsHandedOnWithinAFewFramesWhateverWentAhead() {
        val posted = ArrayDeque<Runnable>()
        val pace = PointerPace(frameNanos = 1L, post = posted::addLast)
        fun wheel() = MouseWheelEvent(target, MouseEvent.MOUSE_WHEEL, 0L, 0, 0, 0, 0, 0, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 1)
        fun press() = MouseEvent(target, MouseEvent.MOUSE_PRESSED, 0L, 0, 0, 0, 1, false, MouseEvent.BUTTON1)
        runBlocking(EachAsked) {
            val frames = launch { pace.handOnFrames() }
            suspend fun frame() {
                repeat(3) { yield() }
                while (posted.isNotEmpty()) posted.removeFirst().run()
            }
            // All in one frame's time: each event of another kind sends the one before ahead of the frame.
            repeat(200) { i ->
                pace.dispatchEvent(MouseEvent(target, MouseEvent.MOUSE_MOVED, 0L, 0, i, 0, 0, false))
                pace.dispatchEvent(wheel())
                if (i % 50 == 0) pace.dispatchEvent(press())
            }
            pace.dispatchEvent(MouseEvent(target, MouseEvent.MOUSE_MOVED, 0L, 0, 1, 0, 0, false))
            repeat(3) { frame() }
            assertFalse(pace.holding, "what was kept is handed on within three frames")
            // A rest: the next move goes at once.
            val before = moves
            pace.dispatchEvent(MouseEvent(target, MouseEvent.MOUSE_MOVED, 1_000L, 0, 2, 0, 0, false))
            assertEquals(before + 1, moves, "the move after a rest goes at once")
            frames.cancel()
        }
    }
}
