package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A rail crossing a block's foot round (a cylinder of 2.2 across one of 4.5 that runs smoothly into the block's front):
 * the curve where they meet, cut where the round meets the front, touches the front there, its distance from it growing
 * as the square of the way along. Its contact with the front is that end of it: a sign that rounding gave the distance
 * placed it a tenth of a micron along, a vertex of its own beside the corner, and the front split there did not close.
 */
class TouchAtCurveEndTest {
    private val rail = Cylinder(Frame(Vec3(0.0, -15.0, 5.0), Vec3.Z, Vec3.X), RAIL)
    private val round = Cylinder(Frame(Vec3(-24.5, 4.499999999999998, ROUND), Vec3(0.0, 0.0, -1.0), Vec3.Y), ROUND)
    private val front = Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z))

    /** Where the rail crosses the line the round meets the front along, either side. */
    private val corners = listOf(1.0, -1.0).map { side -> Vec3(side * sqrt(RAIL * RAIL - (5.0 - ROUND) * (5.0 - ROUND)), 0.0, ROUND) }

    @Test
    fun aTracedCurveEndingWhereItTouchesAPlaneMeetsItAtItsEnd() {
        val tolerance = Tolerance.DEFAULT
        val meeting = intersect(round, rail, tolerance) as SurfaceIntersection.Curves
        val curve = meeting.curves.filterIsInstance<IntersectionCurve>().minBy { curve ->
            corners.maxOf { curve.point(curve.parameter(it)).distanceTo(it) }
        }
        val (from, to) = corners.map(curve::parameter).let { (a, b) -> a to (if (b < a) b + checkNotNull(curve.period) else b) }
        corners.forEach { assertTrue(curve.point(curve.parameter(it)).distanceTo(it) <= tolerance.linear, "the curve passes $it") }
        val met = curveSurfaceContact(curve, from, to, front, tolerance).parameters.map(curve::point)
        corners.forEach { corner ->
            val near = met.filter { it.distanceTo(corner) <= tolerance.linear * NEAR }
            assertTrue(near.size == 1 && near.single().distanceTo(corner) <= tolerance.linear, "met at $corner once: $met")
        }
    }

    private companion object {
        const val RAIL = 2.2
        const val ROUND = 4.5
        const val NEAR = 1e4
    }
}
