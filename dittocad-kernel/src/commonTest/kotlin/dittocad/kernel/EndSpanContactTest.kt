package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Where an arc passes through a thin cylinder just before it ends, or just after it starts, both crossings are found:
 * the arc's distance from the cylinder turns between its last two samples, with no sample beyond to show the turn, as
 * a pocket 0.4 mm wide dragged to 0.4 mm from the end of an 8 mm arc of the reference door-stop part was not cut (large-part
 * edits, 2026-11-17).
 */
class EndSpanContactTest {
    private val arc = Circle(Frame(Vec3.ZERO, Vec3.X, Vec3.Z), 8.0)

    private fun crossings(start: Double, end: Double, at: Double): List<Vec3> {
        // A cylinder 0.4 mm across, upright through the arc's plane, its axis 0.05 mm inside the arc at [at].
        val cylinder = Cylinder(Frame(arc.point(at) * (7.95 / 8.0), Vec3.Y, Vec3.Z), 0.2)
        val found = curveSurfaceContact(arc, start, end, cylinder, Tolerance.DEFAULT).parameters.map(arc::point)
        found.forEach { assertTrue(abs(cylinder.signedDistance(it)) <= Tolerance.DEFAULT.linear) }
        return found
    }

    @Test
    fun aThinCylinderJustBeforeAnArcsEndIsCrossedTwice() {
        val (start, end) = 1.75 * PI to 2.25 * PI
        assertEquals(2, crossings(start, end, end - 0.05).size)
    }

    @Test
    fun aThinCylinderJustAfterAnArcsStartIsCrossedTwice() {
        val (start, end) = 1.75 * PI to 2.25 * PI
        assertEquals(2, crossings(start, end, start + 0.05).size)
    }

    @Test
    fun aThinCylinderOverAnArcsEndIsCrossedOnce() {
        val (start, end) = 1.75 * PI to 2.25 * PI
        assertEquals(1, crossings(start, end, end).size)
    }
}
