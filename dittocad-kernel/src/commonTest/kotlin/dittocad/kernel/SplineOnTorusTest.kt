package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.RegionTraces
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MAJOR = 6.0
private const val MINOR = 1.5
private const val SIDE = 10.0

/**
 * A B-spline sheet resting on a torus, as a washer on an O-ring: level with it all round its top circle, and above it
 * everywhere else. It touches the torus and crosses it nowhere, which is proven from the torus's implicit value along
 * it, with no curve traced: the RC buggy's O-rings and the hexes they sit on were searched for curves over their whole
 * regions, a hundred megabytes each.
 */
class SplineOnTorusTest {
    private val torus = Torus(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), MAJOR, MINOR)

    /** A flat cubic sheet [SIDE] each way about the torus's axis, at [height]. */
    private fun sheet(height: Double): BSplineSurface {
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        return BSplineSurface(
            3,
            3,
            knots,
            knots,
            (0..3).map { i -> (0..3).map { j -> Vec3(-SIDE + 2 * SIDE * i / 3, -SIDE + 2 * SIDE * j / 3, height) } },
        )
    }

    /** The accuracy two parts a file writes meet at. */
    private val accuracy = Tolerance(linear = 1e-3, angular = 1e-6)

    private val region = Aabb(Vec3(-SIDE - 1, -SIDE - 1, -MINOR - 1), Vec3(SIDE + 1, SIDE + 1, MINOR + 1))

    private fun met(sheet: BSplineSurface, within: Aabb = region): Pair<SurfaceIntersection, Long> {
        val before = RegionTraces.covered
        val met = intersect(torus, sheet, accuracy, within, past = 2 * accuracy.linear)
        return met to RegionTraces.covered - before
    }

    @Test
    fun aSheetRestingOnATorusTouchesItWithNoRegionSearched() {
        val (met, searched) = met(sheet(MINOR))
        assertTrue((met as SurfaceIntersection.Curves).curves.isEmpty(), "$met")
        assertEquals(0L, searched, "regions searched")
    }

    @Test
    fun aSheetThroughATorusStillCrossesIt() {
        val (met, _) = met(sheet(MINOR / 2))
        val curves = (met as SurfaceIntersection.Curves).curves
        assertEquals(2, curves.size, "a circle each side of the middle circle")
        assertTrue(
            curves.all { curve ->
                (curve as IntersectionCurve).trace.points.all { abs(torus.signedDistance(it)) <= accuracy.linear }
            },
        )
    }

    @Test
    fun aSheetThroughATorusIsProvenClearOfItWhereItIsAskedAfterAloneWithNoRegionSearched() {
        val hole = Aabb(Vec3(-MINOR, -MINOR, -MINOR), Vec3(MINOR, MINOR, MINOR))
        val (met, searched) = met(sheet(MINOR / 2), hole)
        assertTrue((met as SurfaceIntersection.Curves).curves.isEmpty(), "$met")
        assertEquals(0L, searched, "regions searched")
    }
}
