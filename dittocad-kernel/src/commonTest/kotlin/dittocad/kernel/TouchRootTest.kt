package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A curve that touches a surface meets it once. A touch is found twice where the rounding of the model's sizes is
 * mistaken for a shallow crossing, and its two roots, further apart than the tolerance, leave a sliver of an edge
 * between two corners: a rim filleted 1 mm round 1 mm uprights was cut so, and its shell then refused ("a split
 * face's boundary does not close"). The arc here is the end of that fillet, a quarter circle of 1 mm about a point of
 * the upright's axis, 29 mm from the origin, in a plane through that axis: at its lower end it touches both the
 * block's side and the upright's fillet.
 */
class TouchRootTest {
    private val arc = Circle(Frame(Vec3(0.9999999999999865, 28.99999999999999, 19.0), Vec3.X, Vec3.Z), 0.999999999999999)

    private fun roots(surface: dittocad.kernel.geometry.Surface) =
        curveSurfaceContact(arc, PI / 2, PI, surface, Tolerance.DEFAULT).parameters

    @Test
    fun anArcThatTouchesAPlaneAtItsEndMeetsItOnceThere() {
        assertEquals(listOf(PI), roots(Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z))), "the side x = 0, off the arc's end by rounding")
    }

    @Test
    fun anArcThatTouchesACylinderAtItsEndMeetsItOnceThere() {
        val upright = Cylinder(Frame(Vec3(1.0, 29.0, 0.0), Vec3.X, Vec3.Y), 1.0)
        assertEquals(listOf(PI), roots(upright), "the upright's fillet, about the arc's own axis")
    }
}
