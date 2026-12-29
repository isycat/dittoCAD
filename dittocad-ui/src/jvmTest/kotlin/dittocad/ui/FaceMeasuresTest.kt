package dittocad.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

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

        // A drag's step, evaluated when given, as the engine gives it frames later.
        override fun <T : Any> runApart(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast { done(ended(work)) }
        }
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
        val top = session.evaluation.solids.getValue(BodyId("F1")).faces.single { it.name == FaceName("F1.top") }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", top))))
        setContent { DittoTheme { InspectorContent(session) } }
        waitForIdle()
        onNodeWithText("…").assertExists()
        held.give()
        waitForIdle()
        onNode(reads(Units.shown.area(1600.0)), useUnmergedTree = true).assertExists()
        assertEquals(0, onAllNodes(hasText("…")).fetchSemanticsNodes().size)
    }

    @Test
    fun aStepOfADragWhoseFaceHasNotComeAddsNoRowOfItsOwnSizes() = uiTest {
        // Report 566: "Dragging a face adds 2 extra fields for 1 frame". The step's numbers are the document's at once,
        // its face the engine's frames later; until it comes, their sizes do not match, and the rows stay as they were.
        val held = Held()
        val session = Session(
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
            "block",
            null,
            held,
        )
        val side = session.evaluation.solids.getValue(BodyId("F1")).faces.first { it.name.value.contains("side") }
        val key = FaceKey("F1", side)
        session.view.select(Selection.Faces(listOf(key)))
        setContent { DittoTheme { InspectorContent(session) } }
        held.give()
        waitForIdle()
        // Every row's name and value, in order.
        fun rows() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
            .flatMap { node -> node.config[SemanticsProperties.Text].map { it.text } }
        fun measured(text: String) = text.filterNot(Char::isWhitespace).let { it.endsWith("0mm") || it.endsWith("0mm²") || it == "…" }
        val before = rows()
        val width = assertNotNull(session.faceSizeFields(key).firstNotNullOfOrNull { it.second?.takeIf { size -> size.label == "Width" } })
        session.beginGesture()
        session.setDrivenSize(FeatureId("F1"), width, "50 mm")
        waitForIdle()
        assertEquals(before, rows(), "the step's numbers ahead of its face add no row")
        held.give()
        session.endGesture()
        held.give()
        waitForIdle()
        // Its area and perimeter are the new face's; its rows are those it had.
        assertEquals(before.filterNot(::measured), rows().filterNot(::measured), "and the drag's end none")
    }
}
