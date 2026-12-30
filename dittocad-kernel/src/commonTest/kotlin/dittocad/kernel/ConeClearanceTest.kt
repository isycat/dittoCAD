package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.CurveContactWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.distanceFloor
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConeClearanceTest {
    private val fit = Tolerance.DEFAULT
    private val cone = Cone(Frame.WORLD, 1.5, 1.0)

    @Test
    fun aLongSplineOnlyAsksForDistancesNearTheTwoCrossings() {
        val short = crossings(10)
        assertTrue(short > 0L)
        assertEquals(short, crossings(1000))
    }

    private fun crossings(count: Int): Long {
        val knots = (0..count).map(Int::toDouble)
        val points = knots.map { Vec3(it - 3.25, 0.0, 0.0) }
        val curve = BSplineCurve(1, listOf(knots.first()) + knots + knots.last(), points)
        val before = CurveContactWork.distances
        val contact = curveSurfaceContact(curve, 0.0, count.toDouble(), cone, fit)
        val calls = CurveContactWork.distances - before
        assertFalse(contact.liesOnSurface)
        assertEquals(2, contact.parameters.size)
        assertEquals(1.75, contact.parameters.first(), fit.linear)
        assertEquals(4.75, contact.parameters.last(), fit.linear)
        return calls
    }

    @Test
    fun aClearCircleNeedsNoRootDistances() {
        val circle = Circle(Frame.WORLD.copy(origin = Vec3.X * 12.0), 1.0)
        val before = CurveContactWork.distances
        val contact = curveSurfaceContact(circle, 0.0, 2 * PI, cone, fit)
        assertFalse(contact.liesOnSurface)
        assertTrue(contact.parameters.isEmpty())
        assertEquals(before, CurveContactWork.distances)
    }

    @Test
    fun aCircleTangentBetweenKnotsStillTouches() {
        val circle = Circle(Frame.WORLD.copy(origin = Vec3.X * 3.5), 2.0)
        val contact = curveSurfaceContact(circle, 0.0, 2 * PI, cone, fit)
        assertFalse(contact.liesOnSurface)
        assertEquals(PI, contact.parameters.single(), fit.linear)
    }

    @Test
    fun neitherNappeNorTheTipHasPositiveClearance() {
        val moved = Frame.fromZ(Vec3(1e8, -2e8, 3e8), Vec3(1.0, -2.0, 3.0))
        val skew = Frame(Vec3.ZERO, Vec3(1.0, 0.0, 0.01), Vec3(0.01, 1.0, 0.0))
        for (frame in listOf(Frame.WORLD, moved, skew)) {
            for (slope in listOf(-1.0, 1.0)) {
                val wall = Cone(frame, cone.radius, slope)
                val apex = -wall.radius / slope
                for (height in listOf(apex - 2.0, apex, apex + 2.0)) {
                    val point = wall.point(Vec2(PI / 3, height))
                    assertEquals(0.0, wall.distanceFloor(point))
                    val beside = point + Vec3.X
                    assertTrue(wall.distanceFloor(beside) <= beside.distanceTo(point))
                }
            }
        }
        val back = cone.point(Vec2(0.0, -3.0))
        assertTrue(abs(cone.signedDistance(back)) > fit.linear)
        assertEquals(0.0, cone.distanceFloor(back))
        assertTrue(cone.distanceFloor(Vec3.X * 4.0) > fit.linear)
    }
}
