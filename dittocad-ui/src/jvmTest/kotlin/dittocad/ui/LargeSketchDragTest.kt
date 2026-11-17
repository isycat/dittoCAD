package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Dragging a point of an open sketch of 50 squares, 400 entities, extruded: each step evaluates the part once, unites
 * nothing, and moves the dragged square alone (owner, performance; counted, never timed).
 */
class LargeSketchDragTest {
    private val camera = Camera(Vec3(150.0, 75.0, 0.0), 600.0, -PI / 2, PI / 2 - 0.01)
    private val size = 1600 to 1000

    private fun pixel(x: Double, y: Double): Offset =
        camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    /** The sketch, and each square's corners. */
    private fun squares(): Pair<SketchDefinition, List<List<SketchPointId>>> {
        var sketch = SketchDefinition()
        val all = (0 until 50).map { i ->
            val (x, y) = (i % 10) * 30.0 to (i / 10) * 30.0
            val corners = listOf(x to y, x + 10 to y, x + 10 to y + 10, x to y + 10).map { (px, py) ->
                sketch.addingPoint(px, py).also { sketch = it.first }.second
            }
            corners.indices.forEach { k ->
                val (next, line) = sketch.addingCurve { SketchCurve.Line(it, corners[k], corners[(k + 1) % 4]) }
                sketch = next.constrained(if (k % 2 == 0) SketchConstraint.Horizontal(line) else SketchConstraint.Vertical(line))
            }
            sketch = sketch.constrained(SketchConstraint.Distance(corners[0], corners[1], "10 mm"))
            corners
        }
        return sketch to all
    }

    @Test
    fun eachStepOfADragEvaluatesThePartOnceAndUnitesNothing() {
        val (sketch, corners) = squares()
        val (withSketch, id) = Part().adding("squares", SketchFeature(sketch))
        val session = Session(withSketch.adding("blocks", ExtrudeFeature(ProfileDefinition.Sketched(id), "5 mm")).first, "squares")
        session.view.sketch.open(id)
        val pointer = SketchPointer(session, id, camera, size, reach = 8f)
        val points = { session.evaluation.sketches.getValue(id).geometry.points }
        val still = points()
        // The third square's top right corner, at (70, 10).
        assertTrue(pointer.grab(pixel(70.0, 10.0)), "the corner is picked up")
        val evaluated = session.partsEvaluated
        val unions = Booleans.runs
        repeat(STEPS) { step -> pointer.dragTo(pixel(70.0 + step + 1, 10.0 + 0.5 * (step + 1))) }
        pointer.drop()
        assertTrue(session.partsEvaluated - evaluated <= STEPS + 1, "parts evaluated: ${session.partsEvaluated - evaluated}")
        assertEquals(0L, Booleans.runs - unions, "the squares apart are never united")
        val moved = points().filter { (point, at) -> at.distanceTo(still.getValue(point)) > 1e-9 }.keys
        assertTrue(moved.isNotEmpty() && corners[2].containsAll(moved), "only the dragged square's points moved: $moved")
    }

    private companion object {
        const val STEPS = 10
    }
}
