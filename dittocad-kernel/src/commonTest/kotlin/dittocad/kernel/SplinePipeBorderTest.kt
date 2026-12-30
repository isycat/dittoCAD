package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Marcher
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.PAST_BORDER
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.grevilleAbscissae
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SplinePipeBorderTest {
    private fun steps(spans: Int, way: Double): Long {
        val knots = cubicKnots(spans)
        val points = grevilleAbscissae(knots, 3).map { Vec3.X * (way * it) }
        val spine = BSplineCurve(3, knots, if (way < 0.0) points.asReversed() else points)
        val pipe = Pipe(spine, 1.0, Plane(Frame.WORLD), 0.0)
        val cylinder = Cylinder(Frame(Vec3.Z, Vec3.Y, Vec3.Z), sqrt(2.0))
        val region = Aabb(Vec3(-1.0, 0.5, -0.5), Vec3(1.0, 1.5, 0.5))
        val before = TracingWork.walkSteps
        val trace = assertNotNull(Marcher(Meeting(cylinder, pipe), region).trace(Vec3(way * 0.25, 1.0, 0.0)))
        val inside = trace.points.filter { it.x * way >= 0.0 }
        assertTrue(inside.any { it.x * way >= 1.0 })
        assertTrue(trace.points.any { it.x * way <= 0.0 })
        val margin = region.size.length * PAST_BORDER
        assertTrue(trace.points.drop(1).dropLast(1).all { it.x * way >= -margin })
        for (point in inside) {
            assertEquals(1.0, point.y, Tolerance.DEFAULT.linear)
            assertEquals(0.0, point.z, Tolerance.DEFAULT.linear)
        }
        return TracingWork.walkSteps - before
    }

    @Test
    fun aCylinderCrossingThePipeLeavesAtTheEndRing() {
        for (way in listOf(1.0, -1.0)) {
            val small = steps(10, way)
            assertTrue(small > 0)
            assertEquals(small, steps(1_000, way))
        }
    }
}
