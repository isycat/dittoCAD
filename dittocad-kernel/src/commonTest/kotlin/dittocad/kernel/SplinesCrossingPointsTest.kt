package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val DEGREE = 3
private const val PITCH = 2.0

/** Where between two knots each point of the curve is asked: a share of the way from one to the next. */
private const val BETWEEN = 0.37

/**
 * Two B-spline sheets that cross: each point of their curve between its knots is found by steps over both sheets'
 * parameters at once, from those its trace kept at the knot before it, neither sheet searched over its whole spread.
 * Found by steps in space, each step searched each sheet for its nearest point, and the first of them the whole spread:
 * a Boolean of two splines spent most of its work there (a key ring cut by a copy of itself). The work is counted.
 */
class SplinesCrossingPointsTest {
    private val knots = List(DEGREE + 1) { 0.0 } + listOf(0.25, 0.5, 0.75) + List(DEGREE + 1) { 1.0 }
    private val along = knots.size - DEGREE - 1

    /** A sheet of hills over x and y, cubic each way. */
    private val hills = BSplineSurface(
        DEGREE,
        DEGREE,
        knots,
        knots,
        List(along) { i -> List(along) { j -> Vec3(i * PITCH, j * PITCH, sin(i * 0.9) * cos(j * 0.7)) } },
    )

    /** A wavy wall across it, standing over x and z at y about the middle. */
    private val wall = BSplineSurface(
        DEGREE,
        DEGREE,
        knots,
        knots,
        List(along) { i -> List(along) { k -> Vec3(i * PITCH, along * PITCH / 2 + sin(i * 0.8 + k) * 0.6, (k - 2.5) * PITCH) } },
    )

    private val curve = (
        intersect(hills, wall, Tolerance.DEFAULT, Aabb(Vec3(-1.0, -1.0, -6.0), Vec3(along * PITCH + 1, along * PITCH + 1, 6.0)))
            as SurfaceIntersection.Curves
        ).curves.single() as IntersectionCurve

    @Test
    fun pointsBetweenKnotsSearchNeitherSheetWhole() {
        // Between knots on both sheets: past the hills' border the curve runs on along its slope there, not over its parameters.
        val on = curve.trace.points.map { it.x > 0.0 && it.x < (along - 1) * PITCH }
        val asked = curve.knots.indices.toList().zipWithNext().filter { (a, b) -> on[a] && on[b] }
            .map { (a, b) -> curve.knots[a] + (curve.knots[b] - curve.knots[a]) * BETWEEN }
        val before = hills.searches to wall.searches
        val points = asked.map(curve::point)
        assertEquals(0L, hills.searches - before.first, "whole searches of the hills for ${points.size} points")
        assertEquals(0L, wall.searches - before.second, "whole searches of the wall for ${points.size} points")
        points.forEach { p ->
            assertTrue(
                abs(hills.signedDistance(p)) <= Tolerance.DEFAULT.linear && abs(wall.signedDistance(p)) <= Tolerance.DEFAULT.linear,
                "$p on both",
            )
        }
    }
}
