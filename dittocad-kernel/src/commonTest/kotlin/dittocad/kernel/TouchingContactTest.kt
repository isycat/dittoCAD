package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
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

private const val ROUND = 4.0

/** Where the ball's centre lies on the round's axis, and so where the ball touches the round along a circle. */
private const val BALL_X = -36.0

/**
 * A curve where a hole crosses a round touches a ball of the round's radius centred on the round's axis: the ball and
 * the round touch along a circle, and the curve meets the ball where it crosses that circle, once. It lies within the
 * tolerance of the ball for microns either side of the touch, and was met at a point every span of the tolerance's
 * length along there, each a vertex of its own, a micron or two from the next: a floor round's corner ball beside a
 * hinge hole of the nozzle case was then left a sliver of an edge between two of them, and the fillet could not be resized.
 */
class TouchingContactTest {
    private val hole = Cylinder(Frame(Vec3(-34.0, 0.0, 8.0), Vec3.Z, Vec3.X), 2.2)
    private val round = Cylinder(Frame(Vec3(0.0, 14.0, 7.0), Vec3.Y, Vec3.Z), ROUND)
    private val ball = Sphere(Frame(Vec3(BALL_X, 14.0, 7.0), Vec3.X, Vec3.Y), ROUND)

    private fun touches(tolerance: Tolerance): List<Vec3> {
        val meeting = intersect(hole, round, tolerance) as SurfaceIntersection.Curves
        val curves = meeting.curves.filterIsInstance<IntersectionCurve>()
        assertTrue(curves.isNotEmpty(), "the hole and the round meet in traced curves")
        return curves.flatMap { curve ->
            curveSurfaceContact(curve, 0.0, checkNotNull(curve.period), ball, tolerance).parameters.map(curve::point)
        }
    }

    private fun assertOneContactAtEachTouch(tolerance: Tolerance) {
        val found = touches(tolerance)
        // The hole passes through the round, and each of the two curves it leaves crosses the circle twice.
        assertEquals(4, found.size, "touches found: $found")
        found.forEach {
            assertEquals(BALL_X, it.x, tolerance.linear, "a touch lies on the circle the ball and the round share")
            assertTrue(round.signedDistance(it) <= tolerance.linear && hole.signedDistance(it) <= tolerance.linear)
        }
    }

    @Test
    fun aCurveTouchingABallIsMetOnceAtTheTouch() = assertOneContactAtEachTouch(Tolerance.DEFAULT)

    @Test
    fun aCurveTouchingABallIsMetOnceAtTheTouchAtAFilesTolerance() = assertOneContactAtEachTouch(Tolerance(linear = 1.2e-3))
}
