package dittocad.kernel

import dittocad.kernel.construct.RimSection
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RimSectionTest {
    private val rim = Circle(Frame.WORLD, 5.0)
    private val fit = Tolerance.DEFAULT
    private val old = 0.3

    @Test
    fun bothEndsStayTangentOnEitherSideOfTheRim() {
        listOf(-1.0, 1.0).forEach { side ->
            val radial = Vec3(side * 0.8, 0.6, 0.0)
            val foot = radial * rim.radius
            val offset = (radial + Vec3.Z).normalized()
            val centre = foot + offset * old
            val plane = Plane(Frame.WORLD.copy(origin = Vec3.Y * (centre.y - old), x = Vec3.Z, y = Vec3.X))
            val section = Circle(Frame.fromZ(centre, (offset cross Vec3.Y).normalized()), old)
            val rolling = RimSection(rim, plane, section, fit)
            val size = 0.5
            val contact = assertNotNull(rolling.at(foot, size))
            val at = contact.circle.frame.origin
            val r = rim.radius + size / sqrt(2.0)
            val y = plane.frame.origin.y + size
            assertNear(side * sqrt(r * r - y * y), at.x)
            assertNear(y, at.y)
            assertNear(size / sqrt(2.0), at.z)
            assertNear(0.0, plane.signedDistance(contact.onPlane))
            assertNear(0.0, contact.onRim.distanceTo(rim.point(rim.parameter(contact.onRim))))
            listOf(contact.onRim, contact.onPlane).forEach { p ->
                assertNear(0.0, contact.circle.point(contact.circle.parameter(p)).distanceTo(p))
            }
            assertTrue((section.frame.z dot contact.circle.frame.z) > 0.0)
            assertNull(rolling.at(-foot, size))
        }
    }

    @Test
    fun aPlaneBeyondTheOffsetCircleLeavesNoSection() {
        val foot = Vec3.X * rim.radius
        val centre = foot - Vec3.X * old
        val section = Circle(Frame.WORLD.copy(origin = centre), old)
        val plane = Plane(Frame.fromZ(centre - Vec3.Y * old, Vec3.Y))
        val rolling = RimSection(rim, plane, section, fit)
        assertNull(rolling.at(foot, rim.radius))
        assertNull(rolling.at(foot, rim.radius - old))
    }
}
