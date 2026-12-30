package dittocad.kernel

import dittocad.kernel.construct.commonSection
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoundJointTest {
    private val fit = Tolerance.DEFAULT
    private val path = Ellipse(Frame.WORLD, 5.0, 4.0)
    private val centre = path.point(0.0)
    private val wall = Plane(Frame.WORLD)
    private val pipe = Pipe(path, 1.0, wall, -PI)
    private val cylinder = Cylinder(Frame.fromZ(centre, Vec3.Y), pipe.radius)
    private val old = Circle(Frame.fromZ(centre, -Vec3.Y), 0.5)
    private val ends = (centre + Vec3.X) to (centre + Vec3.Z)

    @Test
    fun theEndOfAnEllipticPipeTurnsAsItDidOnTheCylinderWithoutASearch() {
        for (pair in listOf(pipe to cylinder, cylinder to pipe)) {
            val before = TracingWork.cells
            val ring = assertNotNull(commonSection(old, pair, ends, fit))
            assertEquals(0L, TracingWork.cells - before)
            assertNear(centre, ring.frame.origin)
            assertNear(old.frame.z, ring.frame.z)
            for (angle in listOf(0.0, PI / 2, PI, 3 * PI / 2)) {
                val p = ring.point(angle)
                assertTrue(abs(pipe.signedDistance(p)) <= fit.linear)
                assertTrue(abs(cylinder.signedDistance(p)) <= fit.linear)
            }
        }
    }

    @Test
    fun unequalSizesAnAxisThatMissesOrACornerOffTheRingStillNeedTheOrdinaryMeeting() {
        val shifted = cylinder.copy(frame = Frame.fromZ(centre + Vec3.X, Vec3.Y))
        val crossing = cylinder.copy(frame = Frame.fromZ(centre, Vec3.Z))
        assertNull(commonSection(old, cylinder.copy(radius = old.radius) to pipe, ends, fit))
        assertNull(commonSection(old, shifted to pipe, ends, fit))
        assertNull(commonSection(old, crossing to pipe, ends, fit))
        assertNull(commonSection(old, cylinder to pipe, ends.first to centre, fit))
        assertNull(commonSection(old, cylinder to pipe.copy(spine = path.copy(minor = 2.0)), ends, fit))
    }
}
