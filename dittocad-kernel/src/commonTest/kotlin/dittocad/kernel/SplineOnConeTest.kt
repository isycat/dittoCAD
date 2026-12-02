package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.RegionTraces
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val RADIUS = 10.0
private const val SLOPE = 0.5
private const val HEIGHT = 6.0

/**
 * A B-spline resting on a cone along its border, level with it there, and inside it elsewhere: a pleat of a filter
 * insert in its housing, which a file writes lying on the housing's cone along the pleat's edge. It touches the cone and
 * crosses it nowhere, which is proven from the cone's implicit value along it, as for a plane, a cylinder or a sphere,
 * with no curve traced. Alone, such a pair was refused, the curve along the border too intricate; each pleat of the RC
 * buggy's filter was searched for a curve over its whole region, 73 MB each, and the sliver found between the pleats and
 * the housing was within the file's accuracy.
 */
class SplineOnConeTest {
    private val cone = Cone(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), RADIUS, SLOPE)

    /**
     * A quarter of the cone round its axis as a rational spline from its line along x to its line along y, the former's
     * points moved off the axis by [first] and the latter's by [low] at the bottom and [high] at the top: with [first]
     * nought, its border along x lies on the cone, level with it.
     */
    private fun quarter(low: Double, high: Double, first: Double = 0.0): BSplineSurface {
        val heights = listOf(0.0, HEIGHT)
        val w = sqrt(0.5)
        return BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(
                heights.map { z -> Vec3(RADIUS + SLOPE * z + first, 0.0, z) },
                heights.map { z -> (RADIUS + SLOPE * z).let { Vec3(it, it, z) } },
                heights.zip(listOf(low, high)) { z, moved -> Vec3(0.0, RADIUS + SLOPE * z + moved, z) },
            ),
            listOf(listOf(1.0, 1.0), listOf(w, w), listOf(1.0, 1.0)),
        )
    }

    /** The accuracy two parts a file writes meet at, as the filter and its housing do. */
    private val accuracy = Tolerance(linear = 1e-3, angular = 1e-6)

    private val region = Aabb(Vec3(-1.0, -1.0, -1.0), Vec3(RADIUS + HEIGHT, RADIUS + HEIGHT, HEIGHT + 1))

    private fun met(spline: BSplineSurface): Pair<SurfaceIntersection.Curves, Long> {
        val before = RegionTraces.covered
        val met = intersect(cone, spline, accuracy, region, past = 2 * accuracy.linear)
        return (met as SurfaceIntersection.Curves) to RegionTraces.covered - before
    }

    @Test
    fun aSplineLevelWithAConeAlongItsBorderAndInsideItElsewhereTouchesItWithNoRegionSearched() {
        val (met, searched) = met(quarter(-0.3, -0.3))
        assertTrue(met.curves.isEmpty(), "${met.curves.size} curves")
        assertEquals(0L, searched, "regions searched")
    }

    @Test
    fun aSplineThatLeavesTheConeOnBothSidesStillCrossesIt() {
        val (met, _) = met(quarter(-0.3, 0.3, first = 0.1))
        val curve = met.curves.single() as IntersectionCurve
        assertTrue(curve.trace.points.all { abs(cone.signedDistance(it)) <= accuracy.linear }, "the curve's knots on the cone")
    }
}
