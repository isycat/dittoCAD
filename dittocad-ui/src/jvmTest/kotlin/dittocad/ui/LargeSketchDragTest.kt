package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Dragging a point of an open sketch of 50 squares, 400 entities, extruded: each step solves the sketch once, moving
 * the dragged square alone, and sweeps, meshes and unites nothing; the extrude follows when the drag ends (owner,
 * performance: a drag step well inside a frame; counted, never timed).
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
    fun eachStepOfADragSolvesTheSketchAloneAndItsExtrudeFollowsOnRelease() {
        val (sketch, corners) = squares()
        val (withSketch, id) = Part().adding("squares", SketchFeature(sketch))
        val (part, blocks) = withSketch.adding("blocks", ExtrudeFeature(ProfileDefinition.Sketched(id), "5 mm"))
        val session = Session(part, "squares")
        session.view.sketch.open(id)
        val pointer = SketchPointer(session, id, camera, size, reach = 8f)
        val points = { session.evaluation.sketches.getValue(id).geometry.points }
        val still = points()
        // The third square's top right corner, at (70, 10).
        assertTrue(pointer.grab(pixel(70.0, 10.0)), "the corner is picked up")
        val evaluated = session.partsEvaluated
        val meshed = session.bodiesMeshed
        val unions = Booleans.runs
        var corner = points().getValue(corners[2][2])
        repeat(STEPS) { step ->
            pointer.dragTo(pixel(70.0 + step + 1, 10.0 + 0.5 * (step + 1)))
            val now = points().getValue(corners[2][2])
            assertTrue(now.distanceTo(corner) > 1e-6, "the corner follows the pointer at step $step")
            corner = now
        }
        // Each step solved the sketch once and swept, meshed and united nothing: the extrude waits for the drag to end.
        assertEquals(STEPS, session.partsEvaluated - evaluated, "parts evaluated")
        assertEquals(0, session.bodiesMeshed - meshed, "volumes meshed while dragging")
        assertEquals(0L, Booleans.runs - unions, "unions while dragging")
        val moved = points().filter { (point, at) -> at.distanceTo(still.getValue(point)) > 1e-9 }.keys
        assertTrue(moved.isNotEmpty() && corners[2].containsAll(moved), "only the dragged square's points moved: $moved")
        pointer.drop()
        // Let go, the extrude is made of the sketch as it was left: the third square's blocks as tall as it now is.
        val third = corners[2].map { points().getValue(it) }
        val area = abs((third[1].x - third[0].x) * (third[3].y - third[0].y))
        val volume = MassProperties.of(session.evaluation.bodies.getValue(BodyId(blocks.value))).volume
        assertTrue(abs(volume - 5 * (49 * 100.0 + area)) < 1e-6, "the blocks follow the sketch: $volume, the third square $area")
        assertTrue(abs(area - 100.0) > 1.0, "the third square changed: $area")
        assertEquals(0L, Booleans.runs - unions, "the squares apart are never united")
    }

    private companion object {
        const val STEPS = 10
    }
}
