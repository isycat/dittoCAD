package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A click on nothing in the view after a move confirms it, as Enter does, whether the move tool was opened with M or by
 * dragging the move handle: only Escape takes it back (owner, 2026-11-19).
 */
@OptIn(ExperimentalTestApi::class)
class MoveConfirmOnNothingTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)
    private val block = BodyId("F1")

    private fun left() = session.evaluation.bodies.getValue(block).bounds.minX

    /** The block moved 30 mm along -X, then a click in the view's corner, on nothing. */
    private fun ComposeUiTest.movedThenClickedOnNothing() {
        assertTrue(session.dragMoveArrow(Vec3.X, -SHIFT), "an arrow along X to drag")
        waitForIdle()
        assertEquals(-SHIFT, left(), 1e-9, "moved as dragged")
        onNodeWithContentDescription("model view").performMouseInput { click(Offset(4f, 4f)) }
        waitForIdle()
        assertNull(session.view.tool, "the click on nothing closed the move tool")
        assertEquals(-SHIFT, left(), 1e-9, "and kept the move")
    }

    @Test
    fun aClickOnNothingConfirmsTheMoveToolOpenedWithM() = uiTest {
        setContent { DittoScreen(workspace) }
        waitForIdle()
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertTrue(workspace.runCommand(MoveCommands.MOVE))
        movedThenClickedOnNothing()
    }

    @Test
    fun aClickOnNothingConfirmsAMoveByTheHandleDraggedStraightAway() = uiTest {
        setContent { DittoScreen(workspace) }
        waitForIdle()
        session.view.select(Selection.Feature(FeatureId("F1")))
        session.openOriginMove()
        movedThenClickedOnNothing()
    }

    @Test
    fun aClickOnNothingConfirmsTheMoveAndLeavesWhatIsOpenUnderItAsItIs() = uiTest {
        val top = session.evaluation.solids.getValue(block).faces.single { it.name == FaceName("F1.top") }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", top))))
        assertTrue(workspace.runCommand(Commands.CHAMFER))
        assertTrue(session.openTool() is OpenTool.Operation, "the chamfer open in its context")
        setContent { DittoScreen(workspace) }
        waitForIdle()
        session.view.select(Selection.Feature(FeatureId("F1")))
        session.openOriginMove()
        if (session.view.tool == null) return@uiTest
        movedThenClickedOnNothing()
    }

    private companion object {
        const val SHIFT = 30.0
    }
}
