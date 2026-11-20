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
 * right button and zooming with the wheel, made with one event a frame and with eight, does the same work, compositions
 * of the interface included, frame for frame. What the window check measures in the exe, here without it.
 */
@OptIn(ExperimentalTestApi::class)
class PointerRateWorkTest {
    private fun work(perFrame: Int): Pair<Map<String, Long>, Map<String, Int>> {
        var counted: Pair<Map<String, Long>, Map<String, Int>>? = null
        uiTest {
            val session = Session(SampleModel.document(), SampleModel.TITLE)
            // Made apart from the content, as the app makes it: made within, it reads the camera, and every turn of the
            // view made the window again, the test's own work.
            val workspace = Workspace(session)
            setContent { App(workspace) }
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
    fun eightEventsAFrameDoNoMoreWorkThanOne() {
        val (one, composedOne) = work(1)
        val (eight, composedEight) = work(EIGHT)
        println("one event a frame: $one, $composedOne\neight a frame: $eight, $composedEight")
        assertEquals(composedOne, composedEight, "what was composed")
        assertEquals(one, eight, "the work done")
    }

    private companion object {
        const val FRAMES = 20
        const val EIGHT = 8
        const val STEP = 6f
    }
}
