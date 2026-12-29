package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * With the move tool open and an arrow tapped, waiting for a click on the model, Escape backs out of that wait alone; the
 * tool stays open with what it moved, and the next Escape closes it, one layer a press. A click on nothing or a right
 * click leaves it waiting (docs/ux-standards.md §8).
 */
@OptIn(ExperimentalTestApi::class)
class SnapBackOutTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)

    private fun left() = session.evaluation.bodies.getValue(BodyId("F1")).bounds.minX

    /** The block moved 30 mm along -X in the move tool, then its X arrow tapped: it waits for a click on the model. */
    private fun ComposeUiTest.movedThenTapped() {
        setContent { DittoScreen(workspace) }
        waitForIdle()
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertTrue(workspace.runCommand(MoveCommands.MOVE))
        assertTrue(session.dragMoveArrow(Vec3.X, -SHIFT), "an arrow along X to drag")
        waitForIdle()
        val (feature, handles) = assertNotNull(handlesShown(session), "the move tool's handles")
        session.tapped(feature, listOf(handles.first { !it.ring }))
        waitForIdle()
        assertNotNull(session.view.reaching, "the arrow waits for a click")
    }

    /** The wait is gone, the move tool still open with its move. */
    private fun ComposeUiTest.backedOutOfTheSnapAlone(how: String) {
        waitForIdle()
        assertNull(session.view.reaching, "$how stops the wait")
        assertNotNull(session.view.tool, "$how leaves the move tool open")
        assertEquals(-SHIFT, left(), 1e-9, "$how keeps what it moved")
    }

    @Test
    fun escapeBacksOutOfTheSnapThenCancelsTheTool() = uiTest {
        movedThenTapped()
        assertTrue(workspace.runKeys("Escape"))
        backedOutOfTheSnapAlone("Escape")
        assertTrue(workspace.runKeys("Escape"))
        waitForIdle()
        assertNull(session.view.tool, "a second Escape cancels the tool")
        assertEquals(0.0, left(), 1e-9, "and takes back its move")
    }

    @Test
    fun aClickOnNothingOrARightClickLeavesItWaiting() = uiTest {
        movedThenTapped()
        val waiting = session.view.reaching
        val view = onNodeWithContentDescription("model view")
        view.performMouseInput { click(Offset(4f, 4f)) }
        waitForIdle()
        assertEquals(waiting, session.view.reaching, "a click on nothing")
        view.performMouseInput { rightClick(Offset(4f, 4f)) }
        waitForIdle()
        assertEquals(waiting, session.view.reaching, "a right click")
        assertEquals(-SHIFT, left(), 1e-9, "what it moved is kept")
    }

    @Test
    fun aClickOnNothingWithNoWaitConfirmsTheTool() = uiTest {
        movedThenTapped()
        assertTrue(workspace.runKeys("Escape"))
        onNodeWithContentDescription("model view").performMouseInput { click(Offset(4f, 4f)) }
        waitForIdle()
        assertNull(session.view.tool, "the tool is confirmed")
        assertEquals(-SHIFT, left(), 1e-9, "and keeps its move")
    }

    private companion object {
        const val SHIFT = 30.0
    }
}
