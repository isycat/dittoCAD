package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SketchAxesTest {
    @Test
    fun aLineTakesItsNearerAxisAndThenTheOtherOne() {
        for (end in listOf(Vec2(10.0, 2.0), Vec2(2.0, 10.0), Vec2(10.0, 10.0))) {
            val part = Session(Part(), "line")
            val workspace = Workspace(part)
            part.newSketch()
            val mode = part.view.sketch
            val feature = checkNotNull(mode.feature)
            part.editSketch(feature) { it.withLine(Placed.Free(Vec2(0.0, 0.0)), Placed.Free(end)).first }
            fun drawing() = checkNotNull(sketchOf(part, feature))
            val line = drawing().curves.single()
            val axis = SketchCommands.constraintCommand(ConstraintKind.HORIZONTAL)
            workspace.keymap.bind(SketchCommands.constraintCommand(ConstraintKind.VERTICAL), "Ctrl+Shift+U")
            mode.pick(SketchItem.Curve(line.id), adding = false)
            assertTrue(workspace.runCommand(axis))
            assertEquals(end.x >= end.y, drawing().constraints.single() is SketchConstraint.Horizontal)
            mode.pick(SketchItem.Curve(line.id), adding = false)
            assertTrue(workspace.runKeys("Ctrl+Shift+U"))
            assertEquals(end.x < end.y, drawing().constraints.single() is SketchConstraint.Horizontal)
            val solved = part.evaluation.sketches.getValue(feature).geometry
            val (a, b) = line.points.map { solved.points.getValue(it) }
            assertTrue(a.distanceTo(b) > 0.0)
        }
    }
}
