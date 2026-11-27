package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A crankshaft's web is written as a fan, a B-spline whose one side closes to a point, its first knot span a sliver
 * beside that point, and its faces reach past its other sides. The case's plane crosses it near the point: the curve
 * runs on past a side there, where no slope is carried at the point itself, and its search shrank cells along all of it
 * until refused as too intricate.
 */
class PastAClosedCornerTest {
    @Test
    fun aPlaneCrossingAFanNearItsPointIsMetInACurvePastItsSides() {
        val region = Aabb(Vec3(-RADIUS, -RADIUS, 0.0), Vec3(RADIUS, RADIUS, HEIGHT)).grown(RADIUS)
        val across = Plane(Frame(Vec3(0.0, 0.0, HEIGHT * (1 - NEAR)), Vec3.X, Vec3.Y))
        val met = intersect(fan(), across, Tolerance.DEFAULT, region, Tolerance.DEFAULT.linear + REACH)
        assertTrue(met is SurfaceIntersection.Curves && met.curves.isNotEmpty(), "the plane meets the fan in a curve: $met")
    }

    /**
     * A quarter turn of a fan of [RADIUS] rising to [HEIGHT] at its point, straight along v: each control point where a
     * linear function would put it, at its knots' mean.
     */
    private fun fan(): BSplineSurface {
        val knotsV = listOf(0.0, 0.0, 0.0, 0.0, SLIVER, SLIVER, 1.0, 1.0, 1.0, 1.0)
        val means = (0 until knotsV.size - DEGREE - 1).map { j -> knotsV.subList(j + 1, j + DEGREE + 1).average() }
        val turns = (0..DEGREE).map { i -> PI / 2 * i / DEGREE }
        return BSplineSurface(
            DEGREE,
            DEGREE,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            knotsV,
            turns.map { a -> means.map { v -> Vec3(v * RADIUS * cos(a), v * RADIUS * sin(a), HEIGHT * (1 - v)) } },
        )
    }

    private companion object {
        const val DEGREE = 3
        const val RADIUS = 1.0
        const val HEIGHT = 0.6

        /** The first knot span, a sliver beside the point, and how near the point the plane crosses, in v. */
        const val SLIVER = 0.005
        const val NEAR = 0.04

        /** How far past the fan's sides its faces reach. */
        const val REACH = 0.01
    }
}
