package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A face picked is measured aside, never on the window's thread: a B-spline face's area is hundreds of megabytes of
 * work, and the inspector asks for it the frame the face is picked. Until the measure comes its rows say so; once it
 * comes they show it.
 */
@OptIn(ExperimentalTestApi::class)
class FaceMeasuresTest {
    // Evaluations that run at once, but hold what is asked aside until [give].
    private class Held : Evaluations {
        val waiting = ArrayDeque<() -> Unit>()

        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = EvaluateNow.run(work, done)
        override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) {
            waiting.addLast { done(work()) }
        }

        fun give() {
            while (waiting.isNotEmpty()) waiting.removeFirst()()
        }
    }

    @Test
    fun aFacesAreaIsMeasuredAsideAndShownWhenItComes() = uiTest {
        val held = Held()
        val session = Session(
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
            "block",
            null,
            held,
        )
        val top = session.evaluation.bodies.getValue(BodyId("F1")).faces.single { it.name == FaceName("F1.top") }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", top))))
        setContent { DittoTheme { InspectorContent(session) } }
        waitForIdle()
        onNodeWithText("…").assertExists()
        held.give()
        waitForIdle()
        onNodeWithText(Units.shown.area(1600.0)).assertExists()
        assertEquals(0, onAllNodes(hasText("…")).fetchSemanticsNodes().size)
    }
}
