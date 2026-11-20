package dittocad.ui

import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The tool taken now, chosen again by its button or its key, is put down (owner, 2026-11-20): every tool alike. */
class ToolToggleTest {
    @Test
    fun aSketchToolChosenAgainIsPutDown() {
        val session = Session(Part(), "toggle")
        val workspace = Workspace(session)
        session.newSketch()
        val circle = SketchCommands.toolCommand(SketchTool.CIRCLE)
        assertTrue(workspace.runCommand(circle))
        assertEquals(SketchTool.CIRCLE, session.view.sketch.tool)
        assertTrue(workspace.runCommand(circle))
        assertEquals(SketchTool.SELECT, session.view.sketch.tool, "chosen again: put down")
        // Its key tapped twice does the same, through the one path.
        val keys = workspace.heldKeys
        repeat(2) {
            keys.down(workspace, "C", circle)
            keys.up(workspace, "C")
        }
        assertEquals(SketchTool.SELECT, session.view.sketch.tool, "C, C: put down")
    }

    @Test
    fun aConstructionToolChosenAgainCloses() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session)
        session.view.select(Selection.Empty)
        val before = session.part.features.size
        assertTrue(workspace.runCommand(Commands.ADD_PLANE))
        assertIs<OpenTool.Construct>(session.openTool())
        assertTrue(workspace.runCommand(Commands.ADD_PLANE))
        assertNull(session.openTool(), "chosen again: closed")
        assertEquals(before, session.part.features.size, "nothing made")
        val keys = workspace.heldKeys
        repeat(2) {
            keys.down(workspace, "P", Commands.ADD_PLANE)
            keys.up(workspace, "P")
        }
        assertNull(session.openTool(), "P, P: open, then closed")
    }
}
