package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.MouseInjectionScope
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The pointer's event rate costs nothing: the same motion over the model, a face picked, hovering, panning with the
 * right button and zooming with the wheel, made by a mouse reporting 500 times a second and one reporting 40,000, does
 * the same work, compositions of the interface included, frame for frame. What the window check measures in the exe,
 * here without it and with every event reaching the interface: the exe's pointer pace hands it one a frame at most.
 */
@OptIn(ExperimentalTestApi::class)
class PointerRateWorkTest {
    private fun work(rate: Int): Pair<Map<String, Long>, Map<String, Int>> {
        var counted: Pair<Map<String, Long>, Map<String, Int>>? = null
        uiTest {
            val perFrame = (rate * FRAME_MILLIS / MILLIS_PER_SECOND).toInt()
            val session = Session(SampleModel.document(), SampleModel.TITLE)
            // Made apart from the content, as the app makes it: made within, it reads the camera, and every turn of the
            // view made the window again, the test's own work.
            val workspace = Workspace(session)
            setContent { DittoScreen(workspace) }
            waitForIdle()
            val view = onNodeWithContentDescription("model view")
            val size = view.fetchSemanticsNode().size
            val middle = Offset(size.width / 2f, size.height / 2f)
            view.performMouseInput { click(middle) }
            waitForIdle()
            mainClock.autoAdvance = false
            val before = session.pointerWork() to composedSoFar()

            // A frame's events handed over together, none of the clock passing between them, as the window gets them.
            fun frames(each: MouseInjectionScope.(frame: Int, part: Float) -> Unit) = repeat(FRAMES) { frame ->
                view.performMouseInput { repeat(perFrame) { at -> each(frame, (at + 1f) / perFrame) } }
                mainClock.advanceTimeByFrame()
                waitForIdle()
            }
            val along = { frame: Int, part: Float -> middle + Offset((frame + part - FRAMES / 2f) * STEP, 0f) }
            frames { frame, part -> moveTo(along(frame, part), delayMillis = 0) }
            view.performMouseInput { press(MouseButton.Secondary) }
            frames { frame, part -> moveTo(along(FRAMES - frame, -part), delayMillis = 0) }
            view.performMouseInput { release(MouseButton.Secondary) }
            // Turned by a drag from over nothing: what it turns about is looked for once, as it starts, not with each move.
            val clear = Offset(size.width / 2f, size.height * CLEAR)
            view.performMouseInput { moveTo(clear) }
            view.performMouseInput { press(MouseButton.Primary) }
            frames { frame, part -> moveTo(clear + Offset((frame + part) * STEP, 0f), delayMillis = 0) }
            view.performMouseInput { release(MouseButton.Primary) }
            frames { frame, _ -> scroll(if (frame < FRAMES / 2) -1f / perFrame else 1f / perFrame, ScrollWheel.Vertical) }
            mainClock.autoAdvance = true
            waitForIdle()
            val (work, composed) = before
            counted = session.pointerWork().mapValues { (kind, count) -> count - (work[kind] ?: 0L) } to
                composedSoFar().mapValues { (name, count) -> count - (composed[name] ?: 0) }.filterValues { it > 0 }
        }
        return checkNotNull(counted)
    }

    @Test
    fun aMouseReporting40000TimesASecondDoesNoMoreWorkThanOneReporting500() {
        val (slow, composedSlow) = work(SLOW_HZ)
        val (fast, composedFast) = work(FAST_HZ)
        println("$SLOW_HZ Hz: $slow, $composedSlow\n$FAST_HZ Hz: $fast, $composedFast")
        assertEquals(composedSlow, composedFast, "what was composed")
        assertEquals(slow, fast, "the work done")
        assertEquals(1L, fast["orbit pivots"], "what the turn is about, looked for once for the whole drag")
    }

    private companion object {
        const val FRAMES = 20
        const val SLOW_HZ = 500
        const val FAST_HZ = 40_000
        const val MILLIS_PER_SECOND = 1000L

        // A frame of the test clock, as advanceTimeByFrame advances it.
        const val FRAME_MILLIS = 16L
        const val STEP = 6f

        // How far down the view, as a share of its height, the turn starts over nothing.
        const val CLEAR = 0.12f
    }
}
