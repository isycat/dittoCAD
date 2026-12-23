package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.followsPipe
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SplineOnPipeTest {
    private val guide = Cylinder(Frame.WORLD, 1.0)
    private val track = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.X), 4.0)
    private val branches = (intersect(guide, track, Tolerance.DEFAULT) as SurfaceIntersection.Curves).curves
    private val upper = branches.single { it.point(0.0).z > 0.0 }
    private val lower = branches.single { it.point(0.0).z < 0.0 }
    private val radius = 0.2
    private val fit = Tolerance(linear = 0.0005)

    // On the tangent plane at the top, every centre has z ≤ 4 and a centre at the same y is within 0.2005.
    private fun sheet(bow: Double = 0.0): BSplineSurface {
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        val rows = (0..3).map { i ->
            (0..3).map { j ->
                val rise = if (i in 1..2 && j in 1..2) bow * (2 * j - 3) else 0.0
                Vec3(1.0 + (2 * i - 3) / 300.0, (2 * j - 3) / 100.0, 4.0 + radius + rise)
            }
        }
        return BSplineSurface(3, 3, knots, knots, rows.asReversed())
    }

    @Test
    fun theSheetFitsOnlyTheBranchAboveTheAxis() {
        val spline = sheet()
        assertTrue(spline.followsPipe(upper, guide, track, radius, fit))
        assertFalse(spline.followsPipe(lower, guide, track, radius, fit))
    }

    @Test
    fun theSameEdgesAndMiddleCanHideAnInteriorDeparture() {
        assertFalse(sheet(0.01).followsPipe(upper, guide, track, radius, fit))
    }

    @Test
    fun aReversedSheetWouldOffsetTheOtherWay() {
        val spline = sheet()
        val reversed = spline.copy(net = spline.net.asReversed())
        assertFalse(reversed.followsPipe(upper, guide, track, radius, fit))
    }

    @Test
    fun theLargerRoundMustStayShortOfItsFold() {
        assertFalse(sheet().followsPipe(upper, guide, track, radius, fit, enlarged = 0.99))
    }

    @Test
    fun aCentreOnDifferentSupportsIsNoProof() {
        assertFalse(sheet().followsPipe(upper, guide, track.copy(radius = track.radius + 1.0), radius, fit))
    }
}
