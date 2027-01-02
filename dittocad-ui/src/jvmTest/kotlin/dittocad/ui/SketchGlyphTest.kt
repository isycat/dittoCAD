package dittocad.ui

import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame

class SketchGlyphTest {
    @Test
    fun drawingAndConstrainingUseDistinctMarksInSearch() {
        val commands = Workspace(Session(Part(), "plate")).commandsById
        val marks = listOf(ConstraintKind.CONCENTRIC, ConstraintKind.COINCIDENT, ConstraintKind.TANGENT, ConstraintKind.MIDPOINT)
        val icons = marks.map {
            val command = commands.getValue(SketchCommands.constraintCommand(it))
            assertSame(it.icon, command.icon)
            it.icon
        } + SketchCommands.toolIcon(SketchTool.ARC)
        assertEquals(icons.size, icons.map { it.root }.distinct().size)
        val through = commands.getValue(SketchCommands.pointDrawingCommand(PointDrawing.CIRCLE))
        assertSame(Glyphs.Circle3, through.icon)
        assertNotEquals(SketchCommands.toolIcon(SketchTool.CIRCLE), through.icon)
        assertSame(sweepIcon(Sweep.EXTRUDE), commands.getValue(SketchCommands.EXTRUDE).icon)
    }
}
