package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConeGrazingTest {
    private val fit = Tolerance.DEFAULT
    private val slope = 0.749
    private val cone = Cone(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 10.0, slope)
    private val radius = 0.5
    private val tilted = Vec3(0.6, 0.0, 0.8)
    private val support = cone.radius + radius * sqrt(1.0 + slope * slope)
    private val x = support - (3.0 - 4.0 * slope) * 0.8
    private val frame = Frame(Vec3(x, -2.4, 0.0), tilted, Vec3.Y)
    private val plane = Plane(frame.copy(origin = frame.origin + frame.z * radius))
    private val pipe = Pipe(Ellipse(frame, 5.0, 4.0), radius, plane, 0.0)
    private val around = atan2(3.0, 4.0)
    private val box = Aabb(point(around), point(around)).grown(1.0)
    private val turned = cone.copy(frame = Frame(Vec3.ZERO, Vec3(0.6, 0.8, 0.0), Vec3(-0.8, 0.6, 0.0)))

    private fun point(t: Double) = pipe.point(Vec2(t, 0.0))

    private tailrec fun crossing(inside: Double, outside: Double): Vec3 {
        val a = point(inside)
        if (a.distanceTo(point(outside)) <= fit.linear) return a
        val middle = (inside + outside) / 2.0
        return if (cone.signedDistance(point(middle)) < 0.0) crossing(middle, outside) else crossing(inside, middle)
    }

    private fun roots(): List<Vec3> {
        val inside = around + 0.001
        val ends = listOf(around, around + 0.01)
        assertTrue(cone.signedDistance(point(inside)) < 0.0)
        assertTrue(ends.all { cone.signedDistance(point(it)) > 0.0 })
        return ends.map { crossing(inside, it) }
    }

    @Test
    fun twoCrossingsNearTheSameSupportingPointStayInTheEnclosure() {
        val area = assertNotNull(coneSearch(cone, pipe, box, box.touchGap()))
        assertTrue(area.size.length < box.size.length)
        assertTrue(roots().all { area.contains(it) })
        assertNull(coneSearch(turned, pipe, box, box.touchGap()))
    }

    @Test
    fun theSmallSearchFindsBothCrossingsOfTheNearTangentArc() {
        val reference = assertIs<SurfaceIntersection.Curves>(intersect(turned, pipe, fit, box))
        val answer = assertIs<SurfaceIntersection.Curves>(intersect(cone, pipe, fit, box))
        assertEquals(reference.curves.size, answer.curves.size)
        for (root in roots()) {
            assertTrue(answer.curves.any { it.point(it.parameter(root)).distanceTo(root) <= fit.linear })
        }
    }
}
