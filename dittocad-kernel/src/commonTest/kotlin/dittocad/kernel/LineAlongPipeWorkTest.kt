package dittocad.kernel

import dittocad.kernel.geometry.CurveContactWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A long straight edge of a wall beside a fillet's tube round a rim's ellipse, as along the cat door handle's sides: the
 * edge comes near the tube only where it crosses the rim. It is asked its distance from the tube only there, as no
 * point of the tube lies nearer a point than the ellipse's least distance from it less the radius.
 */
class LineAlongPipeWorkTest {
    private val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
    private val tube = Pipe(Ellipse(frame, MAJOR, MINOR), RADIUS, Plane(frame), 0.0)

    @Test
    fun aLongEdgePassingTheTubeOnceIsAskedOnlyNearIt() {
        // Across the rim along its minor axis, in its plane: it goes into the tube and out again at either end.
        val edge = Line(Vec3(0.0, -LENGTH / 2, 0.0), Vec3.Y)
        val before = CurveContactWork.distances
        val met = curveSurfaceContact(edge, 0.0, LENGTH, tube, Tolerance.DEFAULT)
        val asked = CurveContactWork.distances - before
        assertEquals(4, met.parameters.size, "the edge crosses the tube at either end")
        assertTrue(asked <= MOST_ASKED, "a ${LENGTH.toInt()} mm edge was asked its distance from the tube $asked times")
    }

    /** As along an ellipse, along a traced spine: the loop a ball makes on an upright round, as a fillet's centres run. */
    @Test
    fun aLongEdgePassingATracedTubeIsAskedOnlyNearIt() {
        val upright = Cylinder(frame, UPRIGHT)
        val ball = Sphere(Frame(Vec3(UPRIGHT, 0.0, 0.0), Vec3.X, Vec3.Y), BALL)
        val spine = (intersect(upright, ball, Tolerance.DEFAULT) as SurfaceIntersection.Curves).curves
            .filterIsInstance<IntersectionCurve>().single()
        val traced = Pipe(spine, TRACED_RADIUS, upright, 0.0)
        // Along y through the loop's middle: it comes within the tube's radius of the loop only where it passes the loop.
        val edge = Line(Vec3(UPRIGHT, -LENGTH / 2, 0.0), Vec3.Y)
        val before = CurveContactWork.distances
        val met = curveSurfaceContact(edge, 0.0, LENGTH, traced, Tolerance.DEFAULT)
        val asked = CurveContactWork.distances - before
        assertEquals(4, met.parameters.size, "the edge crosses the tube either side of the loop")
        assertTrue(asked <= MOST_ASKED, "a ${LENGTH.toInt()} mm edge was asked its distance from the tube $asked times")
    }

    private companion object {
        const val UPRIGHT = 6.0
        const val BALL = 2.0
        const val TRACED_RADIUS = 0.5

        const val MAJOR = 30.0
        const val MINOR = 12.0
        const val RADIUS = 1.6
        const val LENGTH = 65.0

        /** Asked at every place sampled along it, 519; only near the tube, 76. */
        const val MOST_ASKED = 100L
    }
}
