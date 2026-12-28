package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.MovedSeedWork
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.curveSurfaceNearest
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OffsetCurveTest {
    private val fit = Tolerance.DEFAULT

    private fun wall(spans: Int): OffsetSurface {
        val ends = (0..spans).map(Int::toDouble)
        val along = listOf(ends.first()) + ends + ends.last()
        val around = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val net = ends.map { z -> listOf(Vec3(4.0, 0.0, z), Vec3(4.0, 4.0, z), Vec3(0.0, 4.0, z)) }
        val weights = ends.map { listOf(1.0, sqrt(0.5), 1.0) }
        return OffsetSurface(BSplineSurface(1, 2, along, around, net, weights), -0.5)
    }

    private fun arc(radius: Double, shift: Double = 0.0) = Circle(Frame(Vec3(shift, 0.0, 3.2), Vec3.X, Vec3.Y), radius)

    @Test
    fun onlyTheFirstPointSearchesTheWall() {
        fun steps(spans: Int): Long {
            val wall = wall(spans)
            val arc = arc(4.5)
            wall.parameters(arc.point(0.1))
            val read = MovedSeedWork.piecesRead
            val before = wall.steps
            assertTrue(curveSurfaceContact(arc, 0.1, 1.4, wall, fit).liesOnSurface)
            assertEquals(0.0, curveSurfaceNearest(arc, 0.1, 1.4, wall, fit), fit.linear)
            assertEquals(0L, MovedSeedWork.piecesRead - read)
            return wall.steps - before
        }
        val small = steps(10)
        assertTrue(small > 0L)
        assertEquals(small, steps(1000))
    }

    @Test
    fun theArcLeavesTheWallAtTheCircleCrossing() {
        val wall = wall(10)
        val radius = 4.45
        val shift = 0.1
        val arc = arc(radius, shift)
        val angle = acos((4.5 * 4.5 - radius * radius - shift * shift) / (2.0 * shift * radius))
        val contact = curveSurfaceContact(arc, 0.1, 1.4, wall, fit)
        assertFalse(contact.liesOnSurface)
        assertEquals(angle, contact.parameters.single(), fit.linear / radius)
        assertEquals(0.0, curveSurfaceNearest(arc, 0.1, 1.4, wall, fit), fit.linear)
    }

    @Test
    fun theBaseAndAClearArcStaySeparate() {
        val wall = wall(10)
        for (radius in listOf(4.0, 4.50001)) {
            val arc = arc(radius)
            val contact = curveSurfaceContact(arc, 0.1, 1.4, wall, fit)
            assertFalse(contact.liesOnSurface)
            assertTrue(contact.parameters.isEmpty())
            assertEquals(abs(radius - 4.5), curveSurfaceNearest(arc, 0.1, 1.4, wall, fit), fit.linear)
        }
    }
}
