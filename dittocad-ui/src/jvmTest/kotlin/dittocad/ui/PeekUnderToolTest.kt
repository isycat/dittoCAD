package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Report 648: in a tool that picks edges, a held key (Ctrl unless rebound) draws the volume as it was before the tool,
 * the edges it took away lit as picked, and a click on one takes it out; let go, the tool's result is drawn again.
 */
@OptIn(ExperimentalTestApi::class)
class PeekUnderToolTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")

    private fun edge(a: String, b: String) = EdgeReference(FaceReference(a), FaceReference(b))

    private fun ComposeUiTest.click(session: Session, x: Double, y: Double, z: Double) {
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        val at = assertNotNull(session.view.camera.project(Vec3(x, y, z), size.width, size.height)).pixel.let {
            Offset(it.x.toFloat(), it.y.toFloat())
        }
        mainClock.advanceTimeBy(CLICKS_APART)
        view.performMouseInput { moveTo(at) }
        waitForIdle()
        view.performMouseInput { click(at) }
        waitForIdle()
    }

    @Test
    fun holdingTheKeyShowsWhatABlendTookAwayAndAClickThereTakesItOut() = uiTest {
        val edges = listOf(edge("F1.bottom", "F1.side0"), edge("F1.side0", "F1.top"))
        val (part, round) = Part().adding("block", block).first.adding("round", BlendFeature(edges, "2 mm", BlendShape.FILLET))
        val session = Session(part, "blend")
        session.view.camera = session.view.camera.turnedTo(Vec3(1.0, -1.0, 1.0).normalized())
        session.view.enter(null, round)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        fun rounds() = session.view.shown.faces.count { makerOf(it) == round }
        assertTrue(rounds() > 0, "the blend's result is drawn")

        onRoot().performKeyInput { keyDown(Key.CtrlLeft) }
        waitForIdle()
        assertTrue(session.view.peeksUnder, "held, the view looks under the blend")
        assertEquals(0, rounds(), "the volume as it was before it")
        assertEquals(2, session.underToolEdges(Pickables(session.view.shown)).size, "both edges it rounds, lit")
        click(session, 20.0, 0.0, 20.0)
        assertEquals(listOf(edges.first()), (session.part.feature(round).definition as BlendFeature).edges, "the edge clicked is out")

        onRoot().performKeyInput { keyUp(Key.CtrlLeft) }
        waitForIdle()
        assertFalse(session.view.peeksUnder, "let go, the result again")
        assertTrue(rounds() > 0)
    }

    @Test
    fun theKeyIsTheKeymapsAndLooksUnderNothingWithNoToolOpen() = uiTest {
        val (part, round) = Part().adding("block", block).first.adding(
            "round",
            BlendFeature(listOf(edge("F1.bottom", "F1.side0")), "2 mm", BlendShape.FILLET),
        )
        val session = Session(part, "blend")
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertEquals("Ctrl", workspace.keymap.keysFor(Commands.PEEK))
        onRoot().performKeyInput { keyDown(Key.CtrlLeft) }
        waitForIdle()
        assertFalse(session.view.peeksUnder, "no tool open, nothing to look under")
        onRoot().performKeyInput { keyUp(Key.CtrlLeft) }
        session.view.enter(null, round)
        waitForIdle()
        // Rebound to Q, Ctrl no longer looks under the tool; Q does.
        workspace.keymap.keymap.copy("mine")
        workspace.keymap.bind(Commands.PEEK, "Q")
        onRoot().performKeyInput { keyDown(Key.CtrlLeft) }
        waitForIdle()
        assertFalse(session.view.peeksUnder)
        onRoot().performKeyInput {
            keyUp(Key.CtrlLeft)
            keyDown(Key.Q)
        }
        waitForIdle()
        assertTrue(session.view.peeksUnder)
        onRoot().performKeyInput { keyUp(Key.Q) }
        waitForIdle()
        assertFalse(session.view.peeksUnder)
    }
}
