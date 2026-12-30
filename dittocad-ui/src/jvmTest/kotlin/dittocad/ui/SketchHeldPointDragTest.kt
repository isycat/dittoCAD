package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A line dragged by its middle moves only its free points: an end held where it is stays there. */
class SketchHeldPointDragTest {
    @Test
    fun aDraggedLineLeavesItsFixedEndWhereItIs() {
        val (s1, a) = SketchDefinition().addingPoint(0.0, 0.0)
        val (s2, b) = s1.addingPoint(LINE, 0.0)
        val (s3, _) = s2.addingCurve { SketchCurve.Line(it, a, b) }
        val (part, id) = Part().adding("sketch", SketchFeature(s3.copy(constraints = listOf(SketchConstraint.Fixed(a)))))
        val session = Session(part, "sketch")
        val camera = Camera(Vec3.ZERO, VIEW_DISTANCE, -PI / 2, PI / 2)
        session.view.camera = camera
        session.view.sketch.open(id)
        val pixel = { x: Double, y: Double ->
            camera.project(Vec3(x, y, 0.0), SIDE, SIDE)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        }
        val pointer = SketchPointer(session, id, camera, SIDE to SIDE, reach = REACH)
        assertTrue(pointer.grab(pixel(LINE / 2, 0.0)), "the line is picked up by its middle")
        pointer.dragTo(pixel(LINE / 2, UP))
        pointer.drop()
        val points = session.evaluation.sketches.getValue(id).geometry.points
        assertEquals(Vec2(0.0, 0.0), points.getValue(a), "the fixed end stays")
        assertTrue(points.getValue(b).y > UP / 2, "the free end follows: ${points[b]}")
    }

    private companion object {
        const val SIDE = 600
        const val VIEW_DISTANCE = 200.0
        const val LINE = 40.0
        const val UP = 10.0
        const val REACH = 8f
    }
}
