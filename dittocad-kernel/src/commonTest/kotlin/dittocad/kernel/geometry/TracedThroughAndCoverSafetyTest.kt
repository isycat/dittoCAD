package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression checks for [tracedThrough] restricting single-branch tracing to followed spline/offset pairs with finite
 * transverse gradients, [Ruled.bendBound] handling pinched rulings without throwing, and [tracedBranches] tracing
 * crossing patches that straddle the region boundary.
 */
class TracedThroughAndCoverSafetyTest {
    private val fit = Tolerance.DEFAULT

    private fun gentlyWavedSheet(): BSplineSurface {
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val net = List(3) { i ->
            List(3) { j ->
                val x = i * 5.0
                val y = j * 5.0
                Vec3(x, y, 0.05 * sin(x * 0.2) + 0.05 * cos(y * 0.2))
            }
        }
        return BSplineSurface(2, 2, knots, knots, net)
    }

    @Test
    fun tracedThroughRefusesAnalyticPairsAndNonFiniteInputsWithoutThrowing() {
        val torus = Torus(Frame.WORLD, major = 6.0, minor = 2.0)
        val plane = Plane(Frame.fromZ(Vec3.ZERO, Vec3(0.0, 0.6, 0.8).normalized()))
        val region = Aabb(Vec3(-10.0, -10.0, -5.0), Vec3(10.0, 10.0, 5.0))
        val start = Vec3(8.0, 0.0, 0.0)
        assertNull(tracedThrough(plane, torus, fit, region, start))
        assertNull(tracedThrough(torus, plane, fit, region, start))

        val cylA = Cylinder(Frame.WORLD, 2.0)
        val cylB = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.X), 3.0)
        assertNull(tracedThrough(cylA, cylB, fit, region, Vec3(2.0, 0.0, 3.0)))

        val sphere = Sphere(Frame.WORLD, 4.0)
        val cone = Cone(Frame(Vec3(2.0, 0.0, 0.0), Vec3.X, Vec3.Y), radius = 2.0, slope = 0.5)
        val nonFinite = Vec3(Double.NaN, 0.0, 0.0)
        assertNull(tracedThrough(sphere, cone, fit, region, nonFinite))

        val sheet = gentlyWavedSheet()
        assertNull(tracedThrough(cylA, sheet, fit, region, nonFinite))
    }

    @Test
    fun tracedThroughFollowsTransverseSplineCrossing() {
        val sheet = gentlyWavedSheet()
        val cyl = Cylinder(Frame.fromZ(Vec3(5.0, 5.0, 0.0), Vec3.Z), 1.5)
        val region = Aabb(Vec3(1.0, 1.0, -2.0), Vec3(9.0, 9.0, 2.0))
        val seed = sheet.point(Vec2(0.65, 0.5))
        val curve = assertNotNull(tracedThrough(cyl, sheet, fit, region, seed))
        assertTrue(curve.trace.closed)
        for (p in curve.trace.points) {
            assertTrue(abs(cyl.signedDistance(p)) <= fit.linear)
            assertTrue(abs(sheet.signedDistance(p)) <= fit.linear)
        }
    }

    @Test
    fun ruledBendBoundReturnsInfinityInsteadOfThrowingOnPinchedRuling() {
        val railA = Line(Vec3.ZERO, Vec3.X)
        val railB = Line(Vec3.ZERO, Vec3(1.0, 1.0, 0.0).normalized())
        val open = Ruled(railA, railB)
        assertTrue(open.bendBound(Vec3(0.1, 0.0, 0.0), 0.1).isInfinite())
        assertTrue(open.bendBound(Vec3.ZERO, 0.1).isInfinite())
        val tabled = Ruled(railA, railB, -2.0..2.0)
        assertTrue(tabled.bendBound(Vec3(0.1, 0.0, 0.0), 0.1).isInfinite())
        assertTrue(tabled.bendBound(Vec3.ZERO, 0.5).isInfinite())
    }

    @Test
    fun coverTracesCrossingPatchStraddlingRegionBoundaryWithoutSpuriousCellExplosion() {
        val sheet = gentlyWavedSheet()
        val plane = Plane(Frame.fromZ(Vec3(1.5, 0.0, 0.0), Vec3.X))
        // Keep the initial patch midpoint near (2.5, 2.5) outside the region while the transverse crossing x = 1.5 runs inside.
        val region = Aabb(Vec3(0.0, 0.0, -1.0), Vec3(2.2, 4.5, 1.0))
        val beforeCells = TracingWork.cells
        val result = tracedBranches(plane, sheet, region, past = 0.0)
        val cellsUsed = TracingWork.cells - beforeCells
        assertTrue(result.curves.isNotEmpty(), "crossing inside region must be traced")
        assertTrue(result.touching.isEmpty(), "transverse crossing must not emit spurious touching branches")
        for (curve in result.curves) {
            val traced = curve as IntersectionCurve
            for (p in traced.trace.points) {
                assertTrue(abs(plane.signedDistance(p)) <= fit.linear)
                assertTrue(abs(sheet.signedDistance(p)) <= fit.linear)
            }
        }
        assertTrue(cellsUsed < 200L, "boundary-straddling flat crossing must not explode cells: $cellsUsed")
    }
}
