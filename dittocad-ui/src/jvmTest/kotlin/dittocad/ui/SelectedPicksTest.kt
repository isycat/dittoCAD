package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMultiModalInput
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Report 318: with a blend, a shell or a draft selected, out of its edit context, Shift and a click on an edge or a face
 * adds it to what the feature acts on, or takes it away, and the feature stays selected.
 */
@OptIn(ExperimentalTestApi::class)
class SelectedPicksTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")

    private fun ComposeUiTest.shown(session: Session, feature: FeatureId) {
        session.view.camera = session.view.camera.turnedTo(Vec3(1.0, -1.0, 1.0).normalized())
        session.view.select(Selection.Feature(feature))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
    }

    private fun ComposeUiTest.shiftClick(session: Session, x: Double, y: Double, z: Double) {
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        val at = assertNotNull(session.view.camera.project(Vec3(x, y, z), size.width, size.height)).pixel.let {
            Offset(it.x.toFloat(), it.y.toFloat())
        }
        mainClock.advanceTimeBy(CLICKS_APART)
        view.performMultiModalInput {
            key { keyDown(Key.ShiftLeft) }
            mouse { click(at) }
            key { keyUp(Key.ShiftLeft) }
        }
        waitForIdle()
    }

    @Test
    fun aSelectedBlendTakesAFaceOrAnEdgeWithShift() = uiTest {
        val edge = EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side0"))
        val chamfer = BlendFeature(listOf(edge), "2 mm", BlendShape.CHAMFER)
        val (part, round) = Part().adding("block", block).first.adding("round", chamfer)
        val session = Session(part, "selected")
        val blend = { session.part.feature(round).definition as BlendFeature }
        shown(session, round)
        shiftClick(session, 20.0, 20.0, 20.0)
        assertEquals(listOf(FaceReference("F1.top")), blend().faces, "Shift and a click on a face adds it")
        assertEquals(Selection.Feature(round), session.view.selection, "the blend stays selected")
        shiftClick(session, 20.0, 20.0, 20.0)
        assertEquals(emptyList(), blend().faces, "and again takes it away")
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun anEdgeAlongARoundStandsForWhatTheRoundBlends() = uiTest {
        val fillet = BlendFeature(emptyList(), "2 mm", BlendShape.FILLET, faces = listOf(FaceReference("F1.top")))
        val (part, round) = Part().adding("block", block).first.adding("round", fillet)
        val session = Session(part, "round edge")
        val blend = { session.part.feature(round).definition as BlendFeature }
        shown(session, round)
        // Where the round off the top meets the side at y = 0: an edge of the round, not one to blend.
        shiftClick(session, 20.0, 0.0, 18.0)
        assertEquals(emptyList(), blend().edges, "no edge named by the blend's own faces: ${blend().edges}")
        // It stands for the face it rounds, taken out as any pick, the last too: nothing picked is no failure (owner, 2026-11-20).
        assertEquals(emptyList(), blend().faces, "it stands for the face it rounds, taken out")
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun aSelectedShellTakesAnOpeningWithShift() = uiTest {
        val hollow = ShellFeature("2 mm", listOf(FaceReference("F1.top")))
        val (part, shell) = Part().adding("block", block).first.adding("shell", hollow)
        val session = Session(part, "shell")
        val open = { (session.part.feature(shell).definition as ShellFeature).open }
        shown(session, shell)
        shiftClick(session, 20.0, 0.0, 10.0)
        assertEquals(2, open().size, "Shift and a click on a face opens it as well: ${open()}")
        assertEquals(Selection.Feature(shell), session.view.selection)
    }
}
