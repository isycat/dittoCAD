package dittocad.kernel

import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val MAJOR = 5.0
private const val MINOR = 0.25

/** How far the plane leans from square to the torus's axis, and how far under the torus's top it passes the axis. */
private const val LEAN = 0.01
private const val UNDER = 0.001
private const val REGION = 32.0

/** The most cells the search for the curve looks at, a quarter above what it takes. */
private const val CELLS = 444_300L

/**
 * A plane a hundredth of a radian off square to a torus's axis, a thousandth under its top, crosses it nearly along
 * it: the curve is told to cross only in cells small enough for that angle, 355,000 of them. A face moved past a
 * file's fillet asks for such a curve (the door stop's move range, report 402), and it was refused as too intricate at
 * 200,000 cells, which are quick for two surfaces in closed form.
 */
class GrazingPlaneTorusTest {
    @Test
    fun aPlaneNearlyAlongATorusCrossesItInACurve() {
        val torus = Torus(Frame.WORLD, MAJOR, MINOR)
        val plane = Plane(Frame.fromZ(Vec3(0.0, 0.0, MINOR - UNDER), Vec3(sin(LEAN), 0.0, cos(LEAN))))
        val region = Aabb(Vec3(-REGION, -REGION, -REGION), Vec3(REGION, REGION, REGION))
        val before = TracingWork.cells
        val found = assertIs<SurfaceIntersection.Curves>(intersect(plane, torus, Tolerance.DEFAULT, region))
        val looked = TracingWork.cells - before
        assertTrue(found.curves.isNotEmpty(), "curves where the plane crosses the torus")
        found.curves.forEach { curve ->
            val middle = curve.point(assertIs<IntersectionCurve>(curve).knots.last() / 2)
            val off = maxOf(abs(plane.signedDistance(middle)), abs(torus.signedDistance(middle)))
            assertTrue(off <= 1e-9, "a curve's middle at $middle lies $off off a surface")
        }
        assertTrue(looked <= CELLS, "the search looked at $looked cells")
    }
}
