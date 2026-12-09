package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.geometry.Plane
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A face dragged by its handle costs the same whatever the pointer's rate: the same drag made by a mouse reporting 500
 * times a second and one reporting 40,000 moves the face as many times and evaluates the part as many times, once a
 * frame at most, the frame's newest place standing for the moves before it (owner: no work for each of a mouse's reports).
 */
@OptIn(ExperimentalTestApi::class)
class HandleDragRateTest {
    private data class Dragged(val steps: Long, val evaluated: Int, val height: Double)

    private fun drag(rate: Int): Dragged {
        var counted: Dragged? = null
        uiTest {
            val perFrame = (rate * FRAME_MILLIS / MILLIS_PER_SECOND).toInt()
            val session = Session(SampleModel.document(), SampleModel.TITLE)
            fun top() = session.scene.faces.filter { makerOf(it.face.name).value == "F2" && it.face.surface is Plane }
                .maxBy { face -> face.face.edges.maxOf { it.startVertex.position.z } }
            session.view.select(Selection.Faces(listOf(top())))
            val handle = checkNotNull(handlesShown(session)).second.single()
            Workspace(session).let { made -> setContent { DittoScreen(made) } }
            waitForIdle()
            val grip = onNode(hasTestTag("$DRAG_HANDLE:${handle.name}"))
            grip.performMouseInput {
                moveTo(center)
                press()
            }
            waitForIdle()
            mainClock.autoAdvance = false
            // Past the drag's slop first, in one move: at either rate the drag is under way as the frames counted start.
            grip.performMouseInput { moveBy(Offset(0f, -SLOP), delayMillis = 0) }
            mainClock.advanceTimeByFrame()
            waitForIdle()
            val steps = session.view.handleSteps.toLong()
            val evaluated = session.partsEvaluated
            // A frame's events handed over together, none of the clock passing between them, as the window gets them.
            repeat(FRAMES) {
                grip.performMouseInput {
                    repeat(perFrame) { moveBy(Offset(0f, -STEP / perFrame), delayMillis = 0) }
                }
                mainClock.advanceTimeByFrame()
                waitForIdle()
            }
            counted = Dragged(
                session.view.handleSteps - steps,
                session.partsEvaluated - evaluated,
                top().face.edges.maxOf { it.startVertex.position.z },
            )
            grip.performMouseInput { release() }
            mainClock.autoAdvance = true
            waitForIdle()
        }
        return checkNotNull(counted)
    }

    @Test
    fun aFaceDraggedByAMouseReporting40000TimesASecondIsEvaluatedNoMoreOftenThanByOneReporting500() {
        val slow = drag(SLOW_HZ)
        val fast = drag(FAST_HZ)
        println("$SLOW_HZ Hz: $slow\n$FAST_HZ Hz: $fast")
        assertEquals(FRAMES.toLong(), slow.steps, "a step a frame: $slow")
        assertEquals(slow.copy(height = 0.0), fast.copy(height = 0.0), "the same steps and evaluations, whatever the rate")
        assertEquals(slow.height, fast.height, PLACE, "the face where the pointer left it, whatever the rate")
    }

    private companion object {
        const val FRAMES = 20
        const val SLOW_HZ = 500
        const val FAST_HZ = 40_000
        const val MILLIS_PER_SECOND = 1000L

        // A frame of the test clock, as advanceTimeByFrame advances it.
        const val FRAME_MILLIS = 16L

        // How far up the pointer goes in a frame, in pixels.
        const val STEP = 4f

        // Further than any touch slop, in pixels.
        const val SLOP = 40f

        // How near the face stands, in millimetres, whatever the pointer's moves added up to in floats.
        const val PLACE = 1e-3
    }
}
