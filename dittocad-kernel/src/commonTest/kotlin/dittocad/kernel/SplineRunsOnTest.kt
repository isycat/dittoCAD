package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SplineRunsOnWork
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.coneLainOn
import dittocad.kernel.geometry.wallLainOn
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.atan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A file's B-spline wall is read as the cone or the cylinder it follows, where it follows one to the file's accuracy. */
class SplineRunsOnTest {
    private fun wall(low: Double, high: Double, fit: Double) = Ruled(
        Circle(Frame.fromZ(Vec3(1.0, 2.0, 3.0), AXIS), low),
        Circle(Frame.fromZ(Vec3(1.0, 2.0, 3.0) + AXIS * HEIGHT, AXIS), high),
    ).asSpline(0.0, SWEEP, fit)

    @Test
    fun aSplineWrittenOverAConeIsReadAsThatCone() {
        val cone = assertNotNull(wall(LOW, HIGH, FIT).wallLainOn(FILE) as? Cone, "the wall is read as a cone")
        assertTrue(abs(abs(atan(cone.slope)) - atan((HIGH - LOW) / HEIGHT)) < FIT, "its slope is the wall's, got ${cone.slope}")
        assertTrue(abs(abs(cone.frame.z dot AXIS) - 1.0) < FIT, "its axis is the wall's, got ${cone.frame.z}")
    }

    @Test
    fun aSplineWrittenOverACylinderIsReadAsThatCylinder() {
        val cylinder = assertNotNull(wall(LOW, LOW, FIT).wallLainOn(FILE) as? Cylinder, "the wall is read as a cylinder")
        assertTrue(abs(cylinder.radius - LOW) < FILE, "its radius is the wall's, got ${cylinder.radius}")
    }

    @Test
    fun theConeNearestASplineIsTheOneItWasWrittenOver() {
        val cone = assertNotNull(wall(LOW, HIGH, FIT).coneLainOn(FILE), "the wall is read as a cone")
        assertTrue(abs(abs(cone.slope) - (HIGH - LOW) / HEIGHT) < FILE, "its slope is the wall's, got ${cone.slope}")
        assertTrue(abs(abs(cone.frame.z dot AXIS) - 1.0) < FIT, "its axis is the wall's, got ${cone.frame.z}")
        assertNull(wall(LOW, HIGH, COARSE).coneLainOn(FILE * FILE), "a wall fitted coarsely lies on none that finely")
    }

    @Test
    fun aNarrowStripOfAConeIsReadAsTheCylinderThatTouchesItAlongItsLength() {
        val strip = Ruled(
            Circle(Frame.fromZ(Vec3(1.0, 2.0, 3.0), AXIS), LOW),
            Circle(Frame.fromZ(Vec3(1.0, 2.0, 3.0) + AXIS * HEIGHT, AXIS), HIGH),
        ).asSpline(0.0, NARROW, FIT)
        val cylinder = assertNotNull(strip.wallLainOn(FILE) as? Cylinder, "the strip is read as a cylinder")
        val along = Vec3(HIGH - LOW, 0.0, HEIGHT).normalized()
        val ruling = Frame.fromZ(Vec3.ZERO, AXIS).let { it.x * along.x + it.z * along.z }
        assertTrue(abs(abs(cylinder.frame.z dot ruling) - 1.0) < NARROW * NARROW, "it lies along the strip, got ${cylinder.frame.z}")
    }

    @Test
    fun aSplineThatFollowsNoWallThatNearlyIsLeftAsItIs() {
        assertNull(wall(LOW, HIGH, COARSE).wallLainOn(FILE * FILE), "a wall fitted coarsely lies on none that finely")
    }

    @Test
    fun aWallIsLookedForOnceForEachAsking() {
        val spline = wall(LOW, HIGH, FIT)
        val before = SplineRunsOnWork.fits
        spline.wallLainOn(FILE)
        assertEquals(1, SplineRunsOnWork.fits - before, "one fit for one asking")
    }

    private companion object {
        val AXIS = Vec3(0.3, -0.2, 0.9).normalized()
        const val LOW = 2.0
        const val HIGH = 2.6
        const val HEIGHT = 3.0
        const val SWEEP = 0.9
        const val NARROW = 0.02
        const val FIT = 1e-6
        const val COARSE = 1e-3
        const val FILE = 1e-3
    }
}
