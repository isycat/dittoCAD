package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The tangent arc, the Arc tool's third way (Shift+A): from the end of a line or an arc, an arc that leaves it smoothly,
 * held touching it, going on from its end as a line does; the line's chain goes on into it and back.
 */
class TangentArcTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")

    // Looking straight down at the XY plane, 800 by 600 pixels.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    private fun click(x: Double, y: Double) = pointer().click(pixel(x, y), adding = false)

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun solved() = part.evaluation.sketches.getValue(sketch)

    private fun arcs() = definition().curves.filterIsInstance<SketchCurve.Arc>()

    // Clicks land on whole pixels, a few millionths of the view off the place asked.
    private fun near(a: Vec2, b: Vec2) = a.distanceTo(b) < 1e-3

    private fun said() = part.view.refused?.said?.texts.orEmpty().joinToString("")

    @Test
    fun aTangentArcIsTheArcToolsThirdWay() {
        assertEquals(
            listOf(SketchTool.ARC, SketchTool.ARC_3_POINTS, SketchTool.TANGENT_ARC),
            SketchWays.tools(assertNotNull(SketchWays.of(SketchTool.ARC))),
        )
    }

    @Test
    fun aLinesChainGoesOnAsATangentArcAndBackAsALine() {
        part.newSketch()
        // Line, two clicks; Shift+A; one click: the arc leaves the line's end level, round to (30, 10).
        workspace.runKeys("L")
        click(0.0, 0.0)
        click(20.0, 0.0)
        workspace.runKeys("Shift+A")
        assertEquals(SketchTool.TANGENT_ARC, part.view.sketch.tool)
        click(30.0, 10.0)
        val arc = arcs().single()
        val points = solved().geometry.points
        assertTrue(near(points.getValue(arc.centre), Vec2(20.0, 10.0)), "centre square off the line's end: ${points.getValue(arc.centre)}")
        assertEquals(10.0, solved().geometry.radii.getValue(arc.id), 1e-3)
        val line = definition().curves.filterIsInstance<SketchCurve.Line>().single()
        assertTrue(SketchConstraint.Tangent(line.id, arc.id, line.end) in definition().constraints, "held touching the line")
        // On from the arc's end, the next turns the other way, round to (40, 20), touching it.
        click(40.0, 20.0)
        val next = arcs().single { it.id != arc.id }
        assertTrue(near(solved().geometry.points.getValue(next.centre), Vec2(40.0, 10.0)), "turning the other way")
        assertTrue(SketchConstraint.RoundsTouching(arc.id, next.id) in definition().constraints, "touching the arc before it")
        // L again: a line on from the last arc's end.
        workspace.runKeys("L")
        click(40.0, 40.0)
        val last = definition().curves.filterIsInstance<SketchCurve.Line>().single { it.id != line.id }
        assertTrue(near(solved().geometry.points.getValue(last.start), Vec2(40.0, 20.0)), "on from the arc's end")
        assertEquals(emptySet(), solved().conflicting, "${solved().problem}")
    }

    @Test
    fun aTangentArcThatCannotSaysWhyByTheClick() {
        part.newSketch()
        workspace.runKeys("L")
        click(0.0, 0.0)
        click(20.0, 0.0)
        workspace.runKeys("Escape")
        workspace.runKeys("Shift+A")
        click(10.0, 30.0)
        assertTrue(said().startsWith("A tangent arc starts"), said())
        click(20.0, 0.0)
        assertNull(part.view.refused, "an end of a line starts it")
        click(40.0, 0.0)
        assertTrue("straight on" in said(), said())
        assertTrue(arcs().isEmpty())
        click(25.0, 5.0)
        assertEquals(1, arcs().size, "a click to one side draws it")
        assertTrue(abs(solved().geometry.radii.getValue(arcs().single().id) - 5.0) < 1e-3)
    }

    @Test
    fun aDragFromTheLinesEndWithTheLineToolDrawsATangentArcAndTheLineGoesOn() {
        part.newSketch()
        workspace.runKeys("L")
        click(0.0, 0.0)
        click(20.0, 0.0)
        // Line tool, 2 clicks, then a drag from the line's end: 4 actions.
        val pointer = pointer()
        assertTrue(pointer.grab(pixel(20.0, 0.0)), "the chain's end is taken for an arc")
        pointer.dragTo(pixel(25.0, 3.0))
        pointer.dragTo(pixel(30.0, 10.0))
        assertTrue(arcs().isEmpty(), "nothing drawn until it is let go")
        pointer.drop()
        val arc = arcs().single()
        assertEquals(10.0, solved().geometry.radii.getValue(arc.id), 1e-3)
        assertEquals(SketchTool.LINE, part.view.sketch.tool, "still the Line tool")
        click(30.0, 30.0)
        val lines = definition().curves.filterIsInstance<SketchCurve.Line>()
        assertEquals(2, lines.size, "the chain goes on from the arc's end")
        assertTrue(near(solved().geometry.points.getValue(lines.last().start), Vec2(30.0, 10.0)))
        assertEquals(emptySet(), solved().conflicting, "${solved().problem}")
    }
}
