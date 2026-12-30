package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Marcher
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.PAST_BORDER
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.grevilleAbscissae
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SplinePipeRunOnTest {
    private val radius = 0.5

    // A straight cubic spine along x from 0 to 1: past x = 1 the pipe runs on as the cylinder its end ring sweeps.
    private val pipe = cubicKnots(4).let { knots ->
        Pipe(BSplineCurve(3, knots, grevilleAbscissae(knots, 3).map { Vec3.X * (it / 4.0) }), radius, Plane(Frame.WORLD), 0.0)
    }

    @Test
    fun pastItsEndRingTheDistanceIsTheRunOnCylinders() {
        for (x in listOf(1.2, 1.5, 3.0)) {
            assertEquals(0.0, pipe.signedDistance(Vec3(x, 0.0, radius)), Tolerance.DEFAULT.linear)
            assertEquals(0.25, pipe.signedDistance(Vec3(x, 0.75, 0.0)), Tolerance.DEFAULT.linear)
        }
        assertEquals(0.0, pipe.signedDistance(Vec3(-0.5, radius, 0.0)), Tolerance.DEFAULT.linear)
    }

    @Test
    fun aCylinderAlongThePipeIsFollowedStraightPastTheEndRing() {
        // A cylinder of radius 0.3 about the line y = 0.6 meets the pipe along two straight lines.
        val cylinder = Cylinder(Frame(Vec3(0.0, 0.6, 0.0), Vec3.Y, Vec3.Z), 0.3)
        val y = (radius * radius - 0.09 + 0.36) / 1.2
        val z = sqrt(radius * radius - y * y)
        val region = Aabb(Vec3(0.25, 0.0, -0.5), Vec3(2.0, 1.0, 0.5))
        val trace = assertNotNull(Marcher(Meeting(cylinder, pipe), region).trace(Vec3(0.75, y, z)))
        val margin = region.size.length * PAST_BORDER
        assertTrue(trace.points.any { it.x > 1.0 + margin })
        for (point in trace.points) {
            assertEquals(y, point.y, Tolerance.DEFAULT.linear)
            assertEquals(z, point.z, Tolerance.DEFAULT.linear)
        }
    }
}
