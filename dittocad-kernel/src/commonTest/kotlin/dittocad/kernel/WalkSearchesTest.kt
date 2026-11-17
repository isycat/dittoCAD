package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

private const val HILL_PIECES = 6
private const val HILLS_WIDE = 12.0
private const val HILLS_HIGH = 0.6
private const val SET_OFF = 0.5

/** The most the base's whole spread is searched for each point of the curve, a quarter above what it takes; 4.3 before. */
private const val MOST_A_POINT = 2.0

/** Low hills over a square, cubic each way. */
private fun hills(): BSplineSurface {
    val along = (0 until HILL_PIECES + 3).map { HILLS_WIDE * it / (HILL_PIECES + 2) }
    val net = along.map { x -> along.map { y -> Vec3(x, y, HILLS_HIGH * sin(x) * cos(0.7 * y)) } }
    return BSplineSurface(3, 3, cubicKnots(HILL_PIECES), cubicKnots(HILL_PIECES), net)
}

/**
 * A curve walked where a plane meets a surface set off from a B-spline, as a face's is while it is moved: at each step
 * the walk asks both surfaces where it stands, where it set out and where it steps to, turn about, and at the end it
 * asked every point's normals again for its tangent. The base kept only the last point it had searched its whole spread
 * for, so each was searched for four times over, a seventh of the time a picked face's range of moves took (cut bench
 * motor "solid 10709.face17", 9.1 s to 7.5 s). The last few are kept now, a point's tangent is the heading its walk took
 * there, and whether two points lie on one part of the surface is asked with the parameters the offset knows.
 */
class WalkSearchesTest {
    private fun searchesAStep(hills: BSplineSurface, met: Surface): Double {
        val plane = Plane(Frame.fromZ(Vec3(HILLS_WIDE / 2, HILLS_WIDE / 2, 0.0), Vec3(1.0, 0.4, 0.2).normalized()))
        val before = hills.searches
        val curves = (intersect(plane, met, Tolerance.DEFAULT, hills.box) as SurfaceIntersection.Curves).curves
            .filterIsInstance<IntersectionCurve>()
        assertTrue(curves.isNotEmpty(), "the plane crosses the hills")
        curves.forEach { curve ->
            listOf(0.25, 0.5, 0.75).map { curve.point(curve.knots.last() * it) }.forEach {
                assertTrue(abs(plane.signedDistance(it)) + abs(met.signedDistance(it)) < 1e-9, "$it lies on both")
            }
        }
        return (hills.searches - before).toDouble() / curves.sumOf { it.knots.size }
    }

    @Test
    fun aCurveWalkedAlongASurfaceSetOffSearchesItsBaseOnceAPoint() {
        val hills = hills()
        val searched = searchesAStep(hills, OffsetSurface(hills, SET_OFF))
        assertTrue(searched <= MOST_A_POINT, "$searched searches of the whole spread a point")
    }
}
