package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The log of view drags' starts is told three times a drag, as it is pressed, leaves the dead zone and first moves the
 * view, whatever the pointer's rate: a drag made of 500 events a second and one of 40,000 tell it the same, and a
 * turn and a pan are told apart.
 */
@OptIn(ExperimentalTestApi::class)
class OrbitStartLogTest {
    private class Told : OrbitStartLog {
        val calls = ArrayList<String>()

        override fun pressed() {
            calls += "pressed"
        }

        override fun leftDeadZone() {
            calls += "left"
        }

        override fun moved(orbit: Boolean, behind: String) {
            calls += if (orbit) "orbit" else "pan"
        }
    }

    @AfterTest
    fun noLog() {
        OrbitStarts.log = null
    }

    private fun told(rate: Int): List<String> {
        val told = Told()
        uiTest {
            val session = Session(SampleModel.document(), SampleModel.TITLE)
            val workspace = Workspace(session)
            setContent { DittoScreen(workspace) }
            waitForIdle()
            val view = onNodeWithContentDescription("model view")
            val size = view.fetchSemanticsNode().size
            val from = Offset(size.width * 0.05f, size.height * 0.9f)
            OrbitStarts.log = told
            mainClock.autoAdvance = false
            val perFrame = rate * FRAME_MILLIS / MILLIS_PER_SECOND
            listOf(MouseButton.Primary, MouseButton.Secondary).forEach { button ->
                view.performMouseInput {
                    moveTo(from)
                    press(button)
                }
                repeat(FRAMES) { frame ->
                    view.performMouseInput {
                        repeat(perFrame) { at -> moveTo(from + Offset((frame + (at + 1f) / perFrame) * STEP, 0f), delayMillis = 0) }
                    }
                    mainClock.advanceTimeByFrame()
                    waitForIdle()
                }
                view.performMouseInput { release(button) }
                mainClock.advanceTimeByFrame()
                waitForIdle()
            }
            OrbitStarts.log = null
        }
        return told.calls
    }

    @Test
    fun eachDragTellsItsStartThreeTimesWhateverThePointersRate() {
        val slow = told(SLOW_HZ)
        assertEquals(listOf("pressed", "left", "orbit", "pressed", "left", "pan"), slow, "a turn, then a pan")
        assertEquals(slow, told(FAST_HZ), "with 80 times the events")
    }

    private companion object {
        const val FRAMES = 12
        const val SLOW_HZ = 500
        const val FAST_HZ = 40_000
        const val MILLIS_PER_SECOND = 1000
        const val FRAME_MILLIS = 16
        const val STEP = 4f
    }
}
