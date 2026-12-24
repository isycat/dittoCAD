package dittocad.kernel

import dittocad.kernel.construct.OffsetRail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OffsetRailTest {
    private val fit = Tolerance.DEFAULT
    private val rail = OffsetRail(fit)

    @Test
    fun bothSidesFollowTheParabolaAcrossAnInteriorKnot() {
        val knots = listOf(0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0)
        val points = listOf(Vec3.ZERO, Vec3(0.5, 0.0, 0.0), Vec3(1.5, 0.5, 0.0), Vec3(2.0, 1.0, 0.0))
        val curve = BSplineCurve(2, knots, points)
        for (distance in listOf(-0.5, 0.5)) {
            val offset = assertNotNull(rail.of(curve, Vec3.Z, distance))
            assertEquals(curve.from, offset.from)
            assertEquals(curve.to, offset.to)
            for (t in listOf(0.0, 1.0 / 3, 0.5, 2.0 / 3, 1.0)) {
                val point = Vec3(2 * t, t * t, 0.0)
                val left = Vec3(-t, 1.0, 0.0).normalized()
                val error = offset.point(t).distanceTo(point + left * distance)
                assertTrue(error <= fit.linear, "At $t the $distance mm offset misses by $error mm")
            }
        }
    }

    @Test
    fun aReversalHasNoContinuousLeftSide() {
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val curve = BSplineCurve(2, knots, listOf(Vec3.X, -Vec3.X, Vec3.X))
        assertNull(rail.of(curve, Vec3.Z, 0.5))
    }
}
