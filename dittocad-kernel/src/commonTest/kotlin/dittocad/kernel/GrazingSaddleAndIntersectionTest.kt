package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Grazing saddles, offset plane clearance and degenerate touching-line intersections. */
class GrazingSaddleAndIntersectionTest {
    private val tolerance = Tolerance.DEFAULT

    /** Quadratic Bézier hyperbolic paraboloid `z(x, y) = ax² − by²` over `[−1, 1] × [−1, 1]`. */
    private fun saddleSurface(a: Double, b: Double): BSplineSurface {
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        // Bernstein basis on [-1, 1]: x² has control values (1, -1, 1) since (1 - t)² - 2t(1 - t) + t² = (2t - 1)².
        val xs = listOf(-1.0, 0.0, 1.0)
        val sq = listOf(1.0, -1.0, 1.0)
        val net = xs.indices.map { i ->
            xs.indices.map { j -> Vec3(xs[i], xs[j], a * sq[i] - b * sq[j]) }
        }
        return BSplineSurface(2, 2, knots, knots, net)
    }

    @Test
    fun planeThroughShallowBSplineSaddleReturnsFourTouchingBranches() {
        val saddle = saddleSurface(5e-5, 1.0)
        val plane = Plane(Frame.WORLD)
        val region = Aabb(Vec3(-1.5, -1.5, -1.5), Vec3(1.5, 1.5, 1.5))
        val met = assertIs<SurfaceIntersection.Curves>(intersect(plane, saddle, tolerance, region))
        assertEquals(4, met.curves.size, "four branches leaving the interior saddle")
        assertEquals(1, met.crossings.size, "one saddle crossing")
        assertTrue(met.crossings.single().distanceTo(Vec3.ZERO) <= tolerance.linear)
        met.curves.forEach { curve ->
            val branch = assertIs<TouchingBranch>(curve)
            for (k in 0..8) {
                val p = branch.point(branch.span * k / 8.0)
                assertTrue(abs(plane.signedDistance(p)) <= tolerance.linear, "off plane by ${plane.signedDistance(p)}")
                assertTrue(abs(saddle.signedDistance(p)) <= tolerance.linear, "off saddle by ${saddle.signedDistance(p)}")
            }
        }
    }

    @Test
    fun separatedOffsetSurfaceAndPlaneReturnNoCurvesWithoutTracing() {
        val base = saddleSurface(0.1, 0.1)
        val offset = OffsetSurface(base, 0.25)
        val region = Aabb(Vec3(-2.0, -2.0, -2.0), Vec3(2.0, 2.0, 2.0))
        // Diagonal plane overlapping the AABB hull's corner but strictly clear of the offset surface.
        val clearPlane = Plane(Frame.fromZ(Vec3(0.0, 0.0, 0.6), Vec3(0.0, 0.0, 1.0)))
        val farOffset = OffsetSurface(saddleSurface(0.1, 0.1), 0.25).let {
            OffsetSurface(
                BSplineSurface(
                    2,
                    2,
                    base.knotsU,
                    base.knotsV,
                    base.net.map { row -> row.map { it + Vec3(0.0, 0.0, 4.0) } },
                ),
                0.25,
            )
        }
        val bendsBefore = TracingWork.bendSearches
        val againstPlane = assertIs<SurfaceIntersection.Curves>(
            intersect(clearPlane, offset, tolerance, region, past = tolerance.linear),
        )
        val againstOffset = assertIs<SurfaceIntersection.Curves>(
            intersect(offset, farOffset, tolerance, Aabb(Vec3(-2.0, -2.0, -2.0), Vec3(2.0, 2.0, 6.0)), past = tolerance.linear),
        )
        assertTrue(againstPlane.curves.isEmpty(), "offset surface keeps clear of the plane")
        assertTrue(againstOffset.curves.isEmpty(), "separated offset surfaces keep apart")
        assertEquals(bendsBefore, TracingWork.bendSearches, "no surface-bend search runs for proven-clear pairs")
    }

    @Test
    fun coneAndCylinderTouchingAlongOneRulingDoNotThrow() {
        val cone = Cone(Frame.WORLD, radius = 1.0, slope = 1.0)
        // Cylinder tangent to the cone along its +x ruling passing through the apex (0, 0, -1).
        val axis = Vec3(1.0, 0.0, 1.0).normalized()
        val normal = Vec3(1.0, 0.0, -1.0).normalized()
        val cylinder = Cylinder(Frame.fromZ(Vec3(0.0, 0.0, -1.0) + normal * 2.0, axis), 2.0)
        val region = Aabb(Vec3(-4.0, -4.0, -4.0), Vec3(4.0, 4.0, 4.0))
        val met = intersect(cone, cylinder, tolerance, region)
        assertTrue(met is SurfaceIntersection.Curves || met is SurfaceIntersection.Unsupported)
    }
}
