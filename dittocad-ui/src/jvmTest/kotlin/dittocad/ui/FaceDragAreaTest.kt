package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A picked face's area is had with each result of a drag that makes it anew, never measured a frame after it shows
 * (owner, 2026-11-18, the plate's top dragged): with the engine's results coming one at a time, and nothing measured
 * aside ever coming, the plate's top as each result shows it has its area.
 */
class FaceDragAreaTest {
    private val waiting = ArrayDeque<() -> Unit>()
    private val engine = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast { done(ended(work)) }
        }

        // What is measured aside never comes.
        override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) = Unit

        override val hasBesides = true
    }
    private val session = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE, evaluations = engine)

    private fun settle() {
        while (waiting.isNotEmpty()) waiting.removeFirst()()
    }

    private fun picked() = (session.view.selection as Selection.Faces).faces.single()

    private fun FaceKey.height() = (face.surface as Plane).frame.origin.z

    @Test
    fun thePlatesTopHasItsAreaInEveryResultShownAsItIsDragged() {
        settle()
        session.view.select(session.scene.faces.filter { it.body == "F1" && it.face.surface is Plane }.maxBy { it.height() })
        settle()
        session.beginGesture()
        var shown = 0
        repeat(STEPS) {
            assertTrue(session.dragPickedFace(STEP), "the top's handle drags")
            while (waiting.isNotEmpty()) {
                waiting.removeFirst()()
                shown++
                assertNotNull(session.view.faceMeasures.areaOf(listOf(picked().face)), "the top's area, shown at ${picked().height()}")
            }
        }
        session.endGesture()
        settle()
        assertTrue(shown >= STEPS)
    }

    private companion object {
        const val STEPS = 6
        const val STEP = 0.5
    }
}
