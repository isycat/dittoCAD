package dittocad.kernel.blend

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SteppedArcLimitsTest {
    private val fit = Tolerance(linear = 0.0001)
    private val ring = Torus(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 6.0, 2.0)
    private val bore = Cylinder(Frame(Vec3(0.0, 0.0, -1.25), Vec3.Z, Vec3.X), 1.0)

    private fun onBoth(cylinder: Cylinder, z: Double): Vec3 {
        val dz = z - cylinder.frame.origin.z
        val x = sqrt(cylinder.radius * cylinder.radius - dz * dz)
        val outer = ring.major + sqrt(ring.minor * ring.minor - z * z)
        return Vec3(x, -sqrt(outer * outer - x * x), z)
    }

    private fun region(a: Vec3, b: Vec3) = Aabb(a, a).including(b).grown(a.distanceTo(b))

    @Test
    fun aCarriedCornerIsPlacedOnBothWallsBeforeTheFirstStep() {
        val from = onBoth(bore, -1.4) + Vec3.X * (fit.linear / 4.0)
        val to = onBoth(bore, -1.1)
        val box = region(from, to)
        for (ends in listOf(from to to, to to from)) {
            val curve = assertNotNull(steppedArc(ring, bore, ends, box, fit))
            val points = curve.trace.points
            val sign = ends.second.z - ends.first.z
            assertTrue(points.zipWithNext().all { (a, b) -> (b.z - a.z) * sign > 0.0 })
            for (p in listOf(points.first(), points.last())) {
                val resolution = Tolerance.DEFAULT.linear
                assertTrue(abs(ring.signedDistance(p)) <= resolution)
                assertTrue(abs(bore.signedDistance(p)) <= resolution)
            }
        }
    }

    @Test
    fun aPoleOneRoundingStepFromTheTorusNeedsTheFullSearch() {
        for (gap in listOf(1.0.nextDown(), 1.0, 1.0.nextUp())) {
            val cylinder = bore.copy(frame = bore.frame.copy(origin = Vec3(0.0, 0.0, -gap)))
            val from = onBoth(cylinder, -1.2)
            val to = onBoth(cylinder, -0.8)
            assertNull(steppedArc(ring, cylinder, from to to, region(from, to), fit))
        }
    }

    @Test
    fun aRegionReachingTheInnerHalfCannotProveAnOpenWalk() {
        val a = onBoth(bore, -1.4)
        val b = onBoth(bore, -1.1)
        val around = Aabb(Vec3(-2.0, -9.0, -3.0), Vec3(2.0, -3.0, 0.0))
        assertNull(steppedArc(bore, ring, a to b, around, fit))
        assertNull(steppedArc(ring, bore, a to b, Aabb(a, a).including(b), fit))
    }
}
