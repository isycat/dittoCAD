package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConeContactLimitsTest {
    private val axis = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
    private val centre = Vec3(13.225, 0.0, 4.3)
    private val room = Vec3(0.5, 0.5, 0.5)
    private val box = Aabb(centre - room, centre + room)

    private fun pipe(x: Double): Pipe {
        val frame = Frame(Vec3(x, 0.0, 0.0), Vec3(0.6, 0.0, 0.8), Vec3.Y)
        val path = Ellipse(frame, 5.0, 4.0)
        return Pipe(path, 0.5, Plane(frame.copy(origin = frame.origin + frame.z * 0.5)), 0.0)
    }

    private fun needsSearch(cone: Cone, pipe: Pipe, region: Aabb = box) {
        assertNull(coneSearch(cone, pipe, region, region.touchGap()))
        assertNull(coneSearch(pipe, cone, region, region.touchGap()))
    }

    @Test
    fun supportAtTheOppositeEndDoesNotMakeAContact() {
        val slope = 0.75 - 1.0 / (1L shl 40)
        val offset = 0.5 * sqrt(1.0 + slope * slope)
        val excursion = 3.0 - slope * 4.0
        val x = 10.0 + offset + excursion
        // Every centre contributing to this box has cos(t) > 0 and x(t) - slope * z(t) = x + excursion * cos(t).
        assertTrue(box.minZ > 0.5 && excursion > 0.0 && x > 10.0 + offset)
        needsSearch(Cone(axis, 10.0, slope), pipe(x))
    }

    @Test
    fun movingBothSurfacesFarFromTheOriginDoesNotMakeAContact() {
        val slope = 0.75 - 1.0 / (1L shl 40)
        val by = Vec3.X * 16384.0
        val base = 10.625
        assertTrue(base - 10.0 > 0.5 * sqrt(1.0 + slope * slope))
        val moved = Cone(axis.copy(origin = by), 10.0, slope)
        needsSearch(moved, pipe(base + by.x), Aabb(box.min + by, box.max + by))
    }

    @Test
    fun aShallowPenetrationHasTwoSidesOfTheCone() {
        val cone = Cone(axis, 10.0, 0.75)
        val penetrating = pipe(10.625 - 1.0 / (1L shl 40))
        val at = penetrating.spine.point(0.0)
        val normal = Vec3(0.8, 0.0, -0.6)
        val tangent = Vec3(0.6, 0.0, 0.8)
        val inward = at - normal * penetrating.radius
        val outward = at + (tangent * 7.0 - normal * 24.0) * (penetrating.radius / 25.0)
        assertTrue(box.contains(inward) && box.contains(outward))
        assertTrue(cone.signedDistance(inward) < 0.0)
        assertTrue(cone.signedDistance(outward) > 0.0)
        needsSearch(cone, penetrating)
    }

    @Test
    fun aClippedEnclosureDoesNotSettleAContact() {
        val cone = Cone(axis, 10.0, 0.75)
        needsSearch(cone, pipe(10.625), Aabb(centre - room, centre + Vec3(0.5, 0.0, 0.5)))
    }
}
