package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConeSearchReachTest {
    @Test
    fun aLongRegionKeepsTheContactReachedFromJustInsideItsEnd() {
        val slope = 20.0
        val unit = sqrt(1.0 + slope * slope)
        val cone = Cone(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 1.0, slope)
        val turned = cone.copy(frame = Frame(Vec3.ZERO, Vec3(0.6, 0.8, 0.0), Vec3(-0.8, 0.6, 0.0)))
        val radius = 0.01
        val frame = Frame(Vec3(cone.radius + radius * unit, 0.0, 0.0), Vec3(slope / unit, 0.0, 1.0 / unit), Vec3.Y)
        val pipe = Pipe(Ellipse(frame, 0.005 * unit, 0.1), radius, Plane(frame.copy(origin = frame.origin + frame.z * radius)), 0.0)
        val middle = Vec3(1.0 + 4.0 / unit, 0.0, 0.2 / unit)
        val offset = Vec3(0.1, 0.0, 0.005)
        val half = Vec3(0.2, 1179648.0, 0.004)
        val centre = middle + Vec3(0.0, 0.140625, offset.z)
        val region = Aabb(centre - half, centre + half)
        assertTrue(region.contains(middle + offset))
        assertTrue(!region.contains(middle - offset))
        val full = tracedBranches(turned, pipe, region)
        val limited = tracedBranches(cone, pipe, region)
        assertEquals(2, full.crossings.size)
        assertEquals(full.crossings.size, limited.crossings.size)
        for (touch in listOf(middle + offset, middle - offset)) {
            assertTrue(full.crossings.any { it.distanceTo(touch) <= Tolerance.DEFAULT.linear })
            assertTrue(limited.crossings.any { it.distanceTo(touch) <= Tolerance.DEFAULT.linear })
        }
    }
}
