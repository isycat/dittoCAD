package dittocad.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import dittocad.kernel.geometry.Plane
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A face's sizes stay the numbers that drive them in every frame of a drag of it (owner, 2026-11-18): with two of the
 * engine's results coming between frames, as they do on the desktop, the inspector reads the picked face found in the
 * result it shows, never the last one's, and the plate's width stands under the plate, above its extent, in every
 * frame.
 */
@OptIn(ExperimentalTestApi::class)
class FaceDragInspectorTest {
    private val waiting = ArrayDeque<() -> Unit>()
    private val engine = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast { done(ended(work)) }
        }
    }
    private val session = Session(SampleModel.document(), SampleModel.TITLE, evaluations = engine)

    private fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.settle() {
        repeat(3) {
            runOnUiThread { while (waiting.isNotEmpty()) waiting.removeFirst()() }
            frame()
        }
    }

    /** Whether the plate's width shows as its number, under the plate and above its extent. */
    private fun ComposeUiTest.widthIsThePlates(): Boolean {
        fun topOf(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top
        val width = topOf("Width") ?: return false
        val extent = topOf("Extent") ?: return false
        return width < extent
    }

    @Test
    fun thePlatesWidthStaysItsNumberInEveryFrameOfADragOfItsTop() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        settle()
        val top = session.scene.faces.filter { it.body == "F1" && it.face.surface is Plane }
            .maxBy { (it.face.surface as Plane).frame.origin.z }
        session.view.select(top)
        settle()
        assertEquals(true, widthIsThePlates(), "before the drag")
        // Frames come one at a time, as the window's clock gives them, never run on to settle.
        mainClock.autoAdvance = false
        runOnUiThread { session.beginGesture() }
        val frames = (1..STEPS).map { step ->
            // One step's result between frames, then two.
            repeat(1 + step % 2) {
                runOnUiThread {
                    session.dragPickedFace(STEP)
                    while (waiting.isNotEmpty()) waiting.removeFirst()()
                }
                waitForIdle()
            }
            frame()
            widthIsThePlates().also { if (!it) println("step $step: the width is not the plate's") }
        }
        runOnUiThread { session.endGesture() }
        mainClock.autoAdvance = true
        settle()
        assertEquals(List(STEPS) { true }, frames, "the plate's width under the plate, frame by frame")
    }

    private companion object {
        const val STEPS = 30
        const val STEP = 0.5
    }
}
